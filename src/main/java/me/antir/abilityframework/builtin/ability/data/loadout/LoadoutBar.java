package me.antir.abilityframework.builtin.ability.data.loadout;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import it.unimi.dsi.fastutil.ints.IntSet;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.data.Names;
import me.antir.abilityframework.data.Tags;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * One named bar of a loadout: a capacity, an accepted-tag filter, and slots holding equipped abilities.
 *
 * <ul>
 * <li>Slots hold {@link AbilityKey}s, saved by name: an unlearned or unloaded ability simply stops
 *     resolving and reads as empty. A key carries its own index, so no slot needs re-resolving after a reload.</li>
 * <li>Layout (name, capacity, filter, flags) comes from a {@link LoadoutAsset} or Java. Only slots and
 *     the cursor persist; a decoded bar is a placeholder reconciled by name ({@link #adoptLayout}).</li>
 * </ul>
 */
public final class LoadoutBar
{
    /** The saved and string form of an empty slot; the key form is {@link AbilityKey#NONE}. */
    public static final String EMPTY = "";

    public static final LoadoutBar[] EMPTY_ARRAY = new LoadoutBar[0];

    private static final String[] NO_TAGS = new String[0];
    private static final int[] NO_INTS = new int[0];

    private String name = "";
    private int capacity;
    /** Empty means an open bar that takes anything. */
    private Tags accepted = Tags.EMPTY;
    /** The authored paths, display only; {@link #accepted} is never rebuilt from these. */
    private String[] acceptedTags = NO_TAGS;
    /** Whether a loadout cycle may land on this bar. False for a bar some system drives. */
    private boolean cyclable = true;
    private boolean allowDuplicates;

    /**
     * True (default): the selection is a cursor the owner parks; slot 0 starts selected and it
     * persists. False: a technique bar where nothing is armed until pressed; the selection is a lease
     * that {@code AbilityLoadoutComponent} releases when the cast ends, and it is never persisted.
     */
    private boolean holdSelection = true;
    /** Where the selection starts and where a released lease returns: 0 when held, -1 when transient. */
    private int defaultHighlight;

    private AbilityKey[] slots = AbilityKey.EMPTY_ARRAY;
    /** -1 for none. */
    private int highlight;

    private transient int[] interned = NO_INTS;
    private transient int internedGeneration = -1;
    /** Set on every content change; cleared by whatever syncs the bar to a client. */
    private transient boolean dirty = true;
    /**
     * Monotonic content-change count, for caches. Separate from {@link #dirty}, which the client sync
     * clears and so cannot key a cache.
     */
    private transient int contentsVersion;

    public LoadoutBar() {}

    /**
     * A bar filtered by dotted tag paths, as {@code Accepts} authors them; open when empty. The filter is
     * not prefix-expanded, so {@code arcane.output.lapse} stays narrow.
     */
    public LoadoutBar(String name, int capacity, String... acceptedTags)
    {
        this(name, capacity, Tags.of(acceptedTags), acceptedTags != null ? acceptedTags : NO_TAGS);
    }

    private LoadoutBar(String name, int capacity, Tags accepted, String[] acceptedTags)
    {
        this.name = name != null ? name : "";
        this.capacity = Math.max(1, capacity);
        this.accepted = accepted;
        this.acceptedTags = acceptedTags;
        this.slots = new AbilityKey[this.capacity];
        Arrays.fill(this.slots, AbilityKey.NONE);
    }

    // ======================== LAYOUT ========================
    public String name() {
        return this.name;
    }

    public int capacity() {
        return this.capacity;
    }

    public boolean isOpen() {
        return this.accepted.isEmpty();
    }

    public String[] acceptedTags() {
        return this.acceptedTags;
    }

    public boolean isCyclable() {
        return this.cyclable;
    }

    public LoadoutBar cyclable(boolean cyclable)
    {
        this.cyclable = cyclable;
        return this;
    }

    /** Whether the same ability may sit in two slots; for sequence bars (a combo string, a rotation). */
    public boolean allowsDuplicates() {
        return this.allowDuplicates;
    }

    public LoadoutBar allowDuplicates(boolean allowDuplicates)
    {
        this.allowDuplicates = allowDuplicates;
        return this;
    }

    /** See {@link #holdSelection}. Also resets the live cursor (only called on a fresh layout). */
    public LoadoutBar holdSelection(boolean holdSelection)
    {
        this.holdSelection = holdSelection;
        this.defaultHighlight = holdSelection ? 0 : -1;
        this.highlight = this.defaultHighlight;
        return this;
    }

    public boolean holdsSelection() {
        return this.holdSelection;
    }

    /** Whether an ability with these tags fits: open bars take anything, else any accepted tag matches. */
    public boolean canAccept(@Nullable IntSet abilityTags) {
        return isOpen() || this.accepted.containsAny(abilityTags);
    }

    /**
     * Whether an ability fits, using the file's tags. A UI hint only: {@code AbilityApi.equip}
     * checks the owner's modded copy.
     */
    public boolean canAccept(@Nullable AbilityKey key)
    {
        if (isOpen()) return true;
        if (key == null || key.isNone()) return false;
        return this.accepted.containsAny(ProgramRegistry.tagsOf(key));
    }

    public boolean canAccept(@Nullable String abilityId)
    {
        if (isOpen()) return true;
        return canAccept(AbilityKey.find(abilityId));
    }

    /**
     * Grows or shrinks the bar, keeping the contents that still fit.
     *
     * @return the abilities a shrink dropped
     */
    public AbilityKey[] resize(int newCapacity)
    {
        newCapacity = Math.max(1, newCapacity);
        if (newCapacity == this.capacity) return AbilityKey.EMPTY_ARRAY;

        AbilityKey[] dropped = AbilityKey.EMPTY_ARRAY;
        if (newCapacity < this.capacity)
        {
            int count = 0;
            for (int i = newCapacity; i < this.capacity; i++)
                if (!this.slots[i].isNone()) count++;

            if (count > 0)
            {
                dropped = new AbilityKey[count];
                for (int i = newCapacity, at = 0; i < this.capacity; i++)
                    if (!this.slots[i].isNone()) dropped[at++] = this.slots[i];
            }
        }

        AbilityKey[] next = new AbilityKey[newCapacity];
        Arrays.fill(next, AbilityKey.NONE);
        System.arraycopy(this.slots, 0, next, 0, Math.min(this.capacity, newCapacity));
        this.slots = next;
        this.capacity = newCapacity;
        if (this.highlight >= newCapacity) this.highlight = newCapacity - 1;
        markDirty();
        return dropped;
    }

    /** Takes on a real bar's layout, keeping this decoded placeholder's contents. */
    public void adoptLayout(LoadoutBar real)
    {
        this.accepted = real.accepted;
        this.acceptedTags = real.acceptedTags;
        this.cyclable = real.cyclable;
        this.allowDuplicates = real.allowDuplicates;
        this.holdSelection = real.holdSelection;
        this.defaultHighlight = real.defaultHighlight;
        // A transient cursor is never restored, whatever an older save said.
        if (!this.holdSelection) this.highlight = this.defaultHighlight;
        resize(real.capacity);
    }

    // ======================== CONTENTS ========================
    /** The ability in a slot, or {@link AbilityKey#NONE}; never null, safe out of range. */
    public AbilityKey slot(int index) {
        return index >= 0 && index < this.capacity ? this.slots[index] : AbilityKey.NONE;
    }

    /** The slot's id, or {@link #EMPTY}. For callers outside the framework still holding strings. */
    public String slotId(int index) {
        return slot(index).name();
    }

    /** The interned index in a slot, or {@link Names#UNKNOWN}. */
    public int internedSlot(int index) {
        return slot(index).index();
    }

    /** @return whether anything changed */
    public boolean setSlot(int index, @Nullable AbilityKey key)
    {
        if (index < 0 || index >= this.capacity) return false;
        AbilityKey value = key != null ? key : AbilityKey.NONE;
        if (this.slots[index] == value) return false;

        this.slots[index] = value;
        markDirty();
        return true;
    }

    public boolean setSlot(int index, @Nullable String abilityId) {
        return setSlot(index, AbilityKey.of(abilityId));
    }

    public boolean clearSlot(int index) {
        return setSlot(index, AbilityKey.NONE);
    }

    /** Empties every slot. @return whether anything was in one */
    public boolean clearAll()
    {
        boolean changed = false;
        for (int i = 0; i < this.capacity; i++)
        {
            if (this.slots[i].isNone()) continue;
            this.slots[i] = AbilityKey.NONE;
            changed = true;
        }
        if (changed) markDirty();
        return changed;
    }

    /** Empties every slot holding this ability. @return how many */
    public int remove(@Nullable AbilityKey key)
    {
        if (key == null || key.isNone()) return 0;
        int removed = 0;
        for (int i = 0; i < this.capacity; i++)
        {
            if (this.slots[i] != key) continue;
            this.slots[i] = AbilityKey.NONE;
            removed++;
        }
        if (removed > 0) markDirty();
        return removed;
    }

    public int remove(@Nullable String abilityId) {
        return remove(AbilityKey.find(abilityId));
    }

    public int indexOf(@Nullable AbilityKey key)
    {
        if (key == null || key.isNone()) return -1;
        for (int i = 0; i < this.capacity; i++)
        {
            if (this.slots[i] == key) return i;
        }
        return -1;
    }

    public int indexOf(@Nullable String abilityId) {
        return indexOf(AbilityKey.find(abilityId));
    }

    public boolean contains(@Nullable AbilityKey key) {
        return indexOf(key) >= 0;
    }

    public boolean contains(@Nullable String abilityId) {
        return indexOf(abilityId) >= 0;
    }

    public int occupiedCount()
    {
        int count = 0;
        for (AbilityKey slot : this.slots)
        {
            if (!slot.isNone()) count++;
        }
        return count;
    }

    public boolean isEmpty() {
        return occupiedCount() == 0;
    }

    /** The first empty slot, or -1 when the bar is full. */
    public int firstEmptySlot()
    {
        for (int i = 0; i < this.capacity; i++)
        {
            if (this.slots[i].isNone()) return i;
        }
        return -1;
    }

    // ======================== SELECTION ========================
    public int highlight() {
        return this.highlight;
    }

    public boolean setHighlight(int index)
    {
        int clamped = index < 0 ? -1 : Math.min(index, this.capacity - 1);
        if (clamped == this.highlight) return false;
        this.highlight = clamped;
        markDirty();
        return true;
    }

    /** Resets the selection to {@link #defaultHighlight}. @return whether it moved */
    public boolean releaseHighlight() {
        return setHighlight(this.defaultHighlight);
    }

    public AbilityKey selected() {
        return slot(this.highlight);
    }

    /**
     * Steps the highlight to the next occupied slot in {@code direction}, wrapping.
     *
     * @return the new highlight, or -1 when the bar holds nothing (highlight unchanged)
     */
    public int cycle(int direction)
    {
        int step = direction < 0 ? -1 : 1;
        int from = this.highlight < 0 ? (step > 0 ? -1 : 0) : this.highlight;
        for (int i = 1; i <= this.capacity; i++)
        {
            int candidate = Math.floorMod(from + step * i, this.capacity);
            if (this.slots[candidate].isNone()) continue;
            setHighlight(candidate);
            return candidate;
        }
        return -1;
    }

    // ======================== INTERNED COLUMN ========================
    /**
     * The slots' interned indexes, for a caller that wants a flat int scan. Rebuilt when the contents
     * change or the program table moves (a reload can bind a key that was unbound).
     */
    public int[] interned()
    {
        int generation = ProgramRegistry.generation();
        if (this.internedGeneration == generation && this.interned.length == this.capacity) return this.interned;

        int[] column = this.capacity == 0 ? NO_INTS : new int[this.capacity];
        for (int i = 0; i < this.capacity; i++)
            column[i] = this.slots[i].index();

        this.interned = column;
        this.internedGeneration = generation;
        return column;
    }

    // ======================== CHANGE TRACKING ========================
    public boolean isDirty() {
        return this.dirty;
    }

    public void clearDirty() {
        this.dirty = false;
    }

    public int contentsVersion() {
        return this.contentsVersion;
    }

    private void markDirty()
    {
        this.dirty = true;
        this.contentsVersion++;
        this.internedGeneration = -1;
    }

    public LoadoutBar copy()
    {
        LoadoutBar copy = new LoadoutBar(this.name, this.capacity, this.accepted, this.acceptedTags);
        copy.cyclable = this.cyclable;
        copy.allowDuplicates = this.allowDuplicates;
        copy.holdSelection = this.holdSelection;
        copy.defaultHighlight = this.defaultHighlight;
        copy.highlight = this.highlight;
        System.arraycopy(this.slots, 0, copy.slots, 0, this.slots.length);
        // Left dirty so the first sync sends it.
        return copy;
    }

    @Override
    public String toString() {
        return "LoadoutBar{" + this.name + " " + occupiedCount() + "/" + this.capacity + "}";
    }

    // ======================== PERSISTENCE ========================
    // Contents only: the layout is reconciled by name, so a save can never override a changed definition.
    private void afterDecode()
    {
        this.capacity = Math.max(1, this.slots.length);
        if (this.slots.length != this.capacity)
        {
            this.slots = Arrays.copyOf(this.slots, this.capacity);
        }
        for (int i = 0; i < this.slots.length; i++)
        {
            if (this.slots[i] == null) this.slots[i] = AbilityKey.NONE;
        }
        if (this.highlight >= this.capacity) this.highlight = this.capacity - 1;
        markDirty();
    }

    public static final BuilderCodec<LoadoutBar> CODEC = BuilderCodec.builder(LoadoutBar.class, LoadoutBar::new)
        .append(new KeyedCodec<>("Name", Codec.STRING, true),
            (b, v) -> b.name = v != null ? v : "", b -> b.name)
        .documentation("The bar's name. Contents are restored into the installed bar with this name.").add()
        .append(new KeyedCodec<>("Slots", Codec.STRING_ARRAY),
            (b, v) -> b.slots = AbilityKey.ofAll(v), b -> AbilityKey.namesOf(b.slots))
        .documentation("Equipped ability ids by slot; an empty string is an empty slot.").add()
        .<Integer>append(new KeyedCodec<>("Highlight", Codec.INTEGER),
            (b, v) -> b.highlight = v != null ? v : 0,
            // A transient bar never writes one; see adoptLayout.
            b -> b.holdSelection && b.highlight != 0 ? b.highlight : null)
        .documentation("The selected slot within this bar; omitted at 0, -1 for no selection. Not written by a bar whose Selection is Transient.").add()
        .afterDecode(LoadoutBar::afterDecode)
        .build();
}
