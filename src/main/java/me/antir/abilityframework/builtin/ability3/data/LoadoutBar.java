package me.antir.abilityframework.builtin.ability3.data;

import me.antir.abilityframework.builtin.ability3.component.AbilityLoadout;
import it.unimi.dsi.fastutil.ints.IntSet;
import me.antir.abilityframework.data.Tags;

import java.util.Arrays;

/**
 * One named bar of an {@link AbilityLoadout} layout: a fixed capacity, an accepted-tag
 * filter (engine interned tag indexes; empty = open, accepts anything), and slots
 * holding ability slot indices ({@link #EMPTY}). Pure ints at runtime; the
 * layout itself (name/capacity/filter) is code-defined and never serialized — only the
 * slot contents persist, via the owning component.
 */
public final class LoadoutBar
{
    public static final int EMPTY = -1;
    private static final int[] NO_DROPS = new int[0];

    private final String name;
    /** Not final: a bar may grow/shrink at runtime via {@link #resize} (code-defined layout). */
    private int capacity;
    /** Accepted category tags as an interned set ({@link Tags#of}); empty = open bar. */
    private final Tags accepted;
    /** The authored spellings, kept for display only; parallel to {@link #accepted}. */
    private final String[] acceptedTags;
    /** Whether a loadout-cycle interaction may make this bar the active one (default true). */
    private boolean cyclable = true;
    /** When true, the same book slot can't be placed twice in this bar (project loadouts opt in). */
    private boolean unique = false;
    private int[] slots;
    /**
     * Set by every write that actually CHANGES this bar's contents; cleared by the loadout watcher
     * after it has diffed and notified ({@code LoadoutSync}).
     *
     * <p>The intended door for slot writes is {@link AbilityLoadout} itself ({@code trySlot},
     * {@code setSlot}, {@code clearSlot}, {@code clearBar}) — it owns the component everyone holds and
     * the change notification. This flag is the BACKSTOP for the fact that {@link AbilityLoadout#bar}
     * hands out the live bar and these setters are public across a package boundary, so a caller can
     * always bypass that door. Keeping the flag here means such a write still notifies instead of
     * silently going missing. Runtime-only: never serialized, and a fresh {@link #copy} starts dirty.
     */
    private boolean dirty = true;

    /** An open bar (no filter) when {@code acceptedTags} is empty. */
    public LoadoutBar(String name, int capacity, String... acceptedTags)
    {
        this.name = name;
        this.capacity = Math.max(1, capacity);
        this.acceptedTags = acceptedTags;
        this.accepted = Tags.of(acceptedTags);
        this.slots = new int[this.capacity];
        Arrays.fill(this.slots, EMPTY);
    }

    public String name() {
        return name;
    }

    public int capacity() {
        return capacity;
    }

    /**
     * Grows or shrinks this bar to {@code newCapacity} (min 1), preserving the slot
     * contents that still fit; new slots start {@link #EMPTY}. Returns the non-empty
     * book slots dropped by a shrink (the tail beyond the new capacity) so callers can
     * react (e.g. reset their progression) — empty when growing or unchanged. The layout
     * is code-defined and never serialized, so this is a runtime-only adjustment.
     */
    public int[] resize(int newCapacity)
    {
        newCapacity = Math.max(1, newCapacity);
        if (newCapacity == capacity) return NO_DROPS;

        int[] dropped = NO_DROPS;
        if (newCapacity < capacity)
        {
            int count = 0;
            for (int i = newCapacity; i < capacity; i++)
                if (slots[i] != EMPTY) count++;
            if (count > 0)
            {
                dropped = new int[count];
                for (int i = newCapacity, at = 0; i < capacity; i++)
                    if (slots[i] != EMPTY) dropped[at++] = slots[i];
            }
        }

        int[] next = new int[newCapacity];
        Arrays.fill(next, EMPTY);
        System.arraycopy(slots, 0, next, 0, Math.min(capacity, newCapacity));
        slots = next;
        capacity = newCapacity;
        dirty = true;
        return dropped;
    }

    /** Whether this bar has no tag filter, i.e. accepts any ability. */
    public boolean isOpen() {
        return accepted.isEmpty();
    }

    /** Whether {@code AbilityLoadout.cycleLoadout} may make this the active bar. */
    public boolean isCyclable() {
        return cyclable;
    }

    /** Marks this bar in/out of the loadout cycle and returns it (fluent layout setup). */
    public LoadoutBar cyclable(boolean cyclable)
    {
        this.cyclable = cyclable;
        return this;
    }

    /** Whether the same ability may be slotted more than once in this bar. */
    public boolean isUnique() {
        return unique;
    }

    /** Forbids (or allows) the same book slot appearing twice in this bar; returns it (fluent setup). */
    public LoadoutBar unique(boolean unique)
    {
        this.unique = unique;
        return this;
    }

    /** The authored accepted-tag spellings (display only; empty = open bar). */
    public String[] acceptedTags() {
        return acceptedTags;
    }

    /**
     * Whether an ability carrying this native interned tag set (the asset's expanded tags) fits
     * this bar. An open bar accepts anything; otherwise ANY of the bar's accepted tags being
     * present accepts (OR semantics), so an ability tagged on several axes fits a bar listing any
     * one of them. An untagged ability only fits open bars. Membership is tested against the set
     * directly — O(accepted tags), no array copy.
     */
    public boolean canAccept(IntSet abilityTags) {
        return isOpen() || accepted.containsAny(abilityTags);
    }

    /** The book slot in bar slot {@code index}, or {@link #EMPTY}. */
    public int slot(int index) {
        return index >= 0 && index < capacity ? slots[index] : EMPTY;
    }

    public void setSlot(int index, int bookSlot)
    {
        if (index < 0 || index >= capacity || slots[index] == bookSlot) return;
        slots[index] = bookSlot;
        dirty = true;
    }

    public void clearSlot(int index)
    {
        setSlot(index, EMPTY);
    }

    public void clearAll()
    {
        if (occupiedCount() == 0) return;
        Arrays.fill(slots, EMPTY);
        dirty = true;
    }

    /** Whether this bar changed since the watcher last {@link #clearDirty cleared} it. */
    public boolean isDirty() {
        return dirty;
    }

    /** Clears the change flag; for the loadout watcher only, after it has diffed and notified. */
    public void clearDirty() {
        dirty = false;
    }

    public int occupiedCount()
    {
        int count = 0;
        for (int slot : slots) {
            if (slot != EMPTY) {
                count++;
            }
        }
        return count;
    }

    public int firstEmptySlot()
    {
        for (int i = 0; i < capacity; i++) {
            if (slots[i] == EMPTY) {
                return i;
            }
        }
        return -1;
    }

    public boolean contains(int bookSlot)
    {
        if (bookSlot < 0) return false;
        for (int slot : slots) {
            if (slot == bookSlot) return true;
        }
        return false;
    }

    /**
     * Fix-up after {@code forgetting an ability}: references to the removed
     * slot empty out, references above it shift down one (the book compacts).
     */
    public void onBookSlotRemoved(int bookSlot)
    {
        for (int i = 0; i < capacity; i++) {
            if (slots[i] == bookSlot) {
                slots[i] = EMPTY;
                dirty = true;
            } else if (slots[i] > bookSlot) {
                slots[i]--;
                dirty = true;
            }
        }
    }

    /** Deep copy with the same layout identity; used by {@link AbilityLoadout#clone()}. */
    public LoadoutBar copy()
    {
        LoadoutBar copy = new LoadoutBar(name, capacity, acceptedTags);
        copy.cyclable = cyclable;
        copy.unique = unique;
        System.arraycopy(slots, 0, copy.slots, 0, slots.length);
        // Left dirty (the constructor default): a copy lands in a component the watcher has never
        // seen, so its first pass must snapshot rather than assume it already matches.
        return copy;
    }
}
