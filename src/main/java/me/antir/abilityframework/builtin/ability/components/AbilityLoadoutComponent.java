package me.antir.abilityframework.builtin.ability.components;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.components.PendingAttach;
import me.antir.abilityframework.builtin.ability.data.cast.Gestures;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.builtin.ability.data.registry.VariantRegistry;
import me.antir.abilityframework.builtin.ability.data.loadout.LoadoutAsset;
import me.antir.abilityframework.builtin.ability.data.loadout.LoadoutBar;
import me.antir.abilityframework.data.Names;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * Which of an entity's known abilities are equipped, and where. A view over the library: a slot
 * naming an ability the entity no longer knows simply stops resolving, so unlearning never touches it.
 *
 * <ul>
 * <li>Installing is additive: {@link #addLayout} appends new bar names and reconciles existing ones
 *     (layout from the caller, contents kept), so install order does not matter.</li>
 * <li>The active bar is stored by name, so bar removal cannot invalidate it.</li>
 * <li>"Is this equipped" is answered only here, from the bars ({@link #equipped()}).</li>
 * </ul>
 */
public final class AbilityLoadoutComponent implements Component<EntityStore>
{
    private static final int[] NO_INTS = new int[0];
    private static final String[] NO_IDS = new String[0];

    private LoadoutBar[] bars = LoadoutBar.EMPTY_ARRAY;
    /** The bar an unqualified press addresses; "" until a layout names one. */
    private String activeBar = "";
    /** Bar to hand focus back to when a pushed (transient) bar is removed while still active. */
    private transient String returnBar = "";

    /**
     * Bars in most-recently-focused order, newest first. Persisted. Lets an item whose key cycles
     * several bars return to the one its owner last had focused ({@link #restoreFocus}) instead of
     * always resetting to the first. Uninstalled names are skipped, not pruned.
     */
    private String[] focusHistory = NO_IDS;

    /**
     * A transient selection taken by a slot press (see {@link LoadoutBar#holdsSelection()}), handed
     * back by {@code LoadoutSystems.Release} once no cast is running from it. Session-only.
     */
    private transient String leaseBar = "";
    private transient int leaseSlot = -1;
    private transient long leaseTick;

    /**
     * An unselect from a short tap, delayed until {@code deferredTick} because the tap may be the first
     * of a {@code Taps: 2} gesture; unselecting at once would drop the standing charge the second tap
     * reads. Only deferred when the selected ability binds a tap gesture
     * ({@code CastAbilityInteraction.finishShortPress}). Session-only.
     */
    private transient String deferredBar = "";
    private transient int deferredSlot = -1;
    private transient long deferredTick;

    /** Sorted interned ids of everything equipped anywhere. */
    private transient int[] equipped = NO_INTS;
    private transient int equippedGeneration = -1;
    /**
     * Sum of every bar's {@link LoadoutBar#contentsVersion()} plus the bar count. Bar versions only
     * increase, so the sum cannot collide.
     */
    private transient long equippedVersion = -1L;

    /** Union of movement states the equipped abilities watch; cached on the same stamp as {@link #equipped}. */
    private transient int armedGestures;
    private transient int armedGeneration = -1;
    private transient long armedVersion = -1L;

    /** Layout or selection changed; bars flag their own contents. */
    private transient boolean dirty = true;

    /** Layout-asset generation the bars were installed from; compared lazily so hot reloads reach online players. */
    private transient int layoutGeneration = -1;

    public static ComponentType<EntityStore, AbilityLoadoutComponent> getComponentType() {
        return AbilityModule.get().getAbilityLoadoutComponentType();
    }


    /**
     * Installs every authored layout if this component has not seen the current generation. Idempotent.
     *
     * <p>Run by {@link #layout()} on every read, so a component fetched with a plain {@code getComponent}
     * is as current as one fetched any other way. The generation is stamped BEFORE installing because
     * {@link #addLayout} reads the bars through {@link #layout()} and would otherwise re-enter.
     */
    public void installIfStale()
    {
        int current = ProgramRegistry.generation();
        if (this.layoutGeneration == current) return;
        this.layoutGeneration = current;

        for (LoadoutAsset layout : LoadoutAsset.all())
            addLayout(layout.mint(), layout.active());
    }

    /** The bars, with any layout from a newer asset generation installed first. Every read goes through here. */
    private LoadoutBar[] layout()
    {
        installIfStale();
        return this.bars;
    }

    // ======================== LAYOUT ========================
    public boolean hasLayout() {
        return layout().length > 0;
    }

    public int barCount() {
        return layout().length;
    }

    /** Live bars; adding or removing goes through this component. */
    public LoadoutBar[] bars() {
        return layout();
    }

    @Nullable
    public LoadoutBar barAt(int index)
    {
        LoadoutBar[] bars = layout();
        return index >= 0 && index < bars.length ? bars[index] : null;
    }

    /** Case-insensitive, because a command types it. */
    @Nullable
    public LoadoutBar bar(@Nullable String name) {
        return barAt(barIndexOf(name));
    }

    public int barIndexOf(@Nullable String name)
    {
        if (name == null || name.isEmpty()) return -1;
        LoadoutBar[] bars = layout();
        for (int i = 0; i < bars.length; i++)
        {
            if (bars[i].name().equalsIgnoreCase(name)) return i;
        }
        return -1;
    }

    /**
     * Installs bars additively by name, so consumers never clobber each other.
     *
     * @param defaultActive the bar to focus when nothing is focused yet, or null
     */
    public void addLayout(@Nullable LoadoutBar[] layout, @Nullable String defaultActive)
    {
        if (layout != null)
        {
            for (LoadoutBar real : layout)
            {
                if (real == null) continue;
                LoadoutBar existing = bar(real.name());
                if (existing == null)
                {
                    append(real);
                    continue;
                }
                if (existing == real) continue;
                // The existing object adopts the layout, so references other holders have stay live.
                existing.adoptLayout(real);
                this.dirty = true;
            }
        }

        // Only when nothing is focused: a later layout must not steal the owner's (or persisted) focus.
        if (bar(this.activeBar) == null) setActiveBar(defaultActive != null ? defaultActive : firstCyclableBarName());
        markEquippedStale();
    }

    /** Appends and focuses a transient bar (domain kit, minigame), remembering the previous focus. */
    public void pushBar(LoadoutBar bar)
    {
        append(bar);
        this.returnBar = this.activeBar;
        this.activeBar = bar.name();
        recordFocus(this.activeBar);
        this.dirty = true;
    }

    /** Removes a bar; if it was focused, focus returns to what {@link #pushBar} remembered. */
    public boolean removeBar(@Nullable String name)
    {
        int index = barIndexOf(name);
        if (index < 0) return false;

        LoadoutBar[] bars = layout();
        LoadoutBar removed = bars[index];
        LoadoutBar[] next = bars.length == 1 ? LoadoutBar.EMPTY_ARRAY : new LoadoutBar[bars.length - 1];
        System.arraycopy(bars, 0, next, 0, index);
        System.arraycopy(bars, index + 1, next, index, next.length - index);
        this.bars = next;

        if (removed.name().equalsIgnoreCase(this.activeBar))
        {
            String back = this.returnBar;
            this.activeBar = bar(back) != null ? back : firstCyclableBarName();
            recordFocus(this.activeBar);
        }
        if (removed.name().equalsIgnoreCase(this.returnBar)) this.returnBar = "";
        this.dirty = true;
        markEquippedStale();
        return true;
    }

    /**
     * Moves an installed bar to sit right after another. Bar order is the {@link #cycleBar} order and
     * the menu tab order; it persists, and {@link #addLayout} leaves it alone.
     *
     * @return whether the array changed
     */
    public boolean moveBarAfter(@Nullable String name, @Nullable String afterName)
    {
        int from = barIndexOf(name);
        int anchor = barIndexOf(afterName);
        if (from < 0 || anchor < 0 || from == anchor) return false;

        // Lifting out an earlier element shifts the anchor down one.
        int to = from < anchor ? anchor : anchor + 1;
        if (from == to) return false;

        LoadoutBar[] bars = layout();
        LoadoutBar moved = bars[from];
        if (from < to)
            System.arraycopy(bars, from + 1, bars, from, to - from);
        else
            System.arraycopy(bars, to, bars, to + 1, from - to);
        bars[to] = moved;

        this.dirty = true;
        markEquippedStale();
        return true;
    }

    private void append(LoadoutBar bar)
    {
        LoadoutBar[] bars = layout();
        int at = bars.length;
        this.bars = Arrays.copyOf(bars, at + 1);
        this.bars[at] = bar;
        this.dirty = true;
        markEquippedStale();
    }

    private String firstCyclableBarName()
    {
        LoadoutBar[] bars = layout();
        for (LoadoutBar bar : bars)
        {
            if (bar.isCyclable()) return bar.name();
        }
        return bars.length > 0 ? bars[0].name() : "";
    }

    // ======================== SELECTION ========================
    public String activeBarName() {
        return this.activeBar;
    }

    @Nullable
    public LoadoutBar activeBar() {
        return bar(this.activeBar);
    }

    /** The named bar, or the focused one when {@code barName} is null or empty. */
    @Nullable
    private LoadoutBar barOrActive(@Nullable String barName) {
        return barName == null || barName.isEmpty() ? activeBar() : bar(barName);
    }

    /** @return whether focus moved */
    public boolean setActiveBar(@Nullable String name)
    {
        String value = name != null ? name : "";
        // Recorded even when focus did not move: re-focusing still says which bar is wanted.
        recordFocus(value);
        if (value.equalsIgnoreCase(this.activeBar)) return false;
        this.activeBar = value;
        this.dirty = true;
        return true;
    }

    /**
     * Focuses whichever of {@code candidates} was focused most recently, else {@code fallback}.
     *
     * @return the bar now focused, or null when neither the history nor the fallback named one
     */
    @Nullable
    public LoadoutBar restoreFocus(@Nullable String[] candidates, @Nullable String fallback)
    {
        LoadoutBar bar = recentBarOf(candidates, fallback);
        if (bar == null) return null;
        setActiveBar(bar.name());
        return bar;
    }

    /** What {@link #restoreFocus} would focus, without focusing it (for readouts). */
    @Nullable
    public LoadoutBar recentBarOf(@Nullable String[] candidates, @Nullable String fallback)
    {
        if (candidates != null && candidates.length > 0)
        {
            for (String remembered : this.focusHistory)
            {
                if (remembered == null || remembered.isEmpty()) continue;
                if (!namedIn(candidates, remembered)) continue;
                LoadoutBar bar = bar(remembered);
                if (bar != null) return bar;
            }
        }

        return bar(fallback);
    }

    private static boolean namedIn(String[] names, String name)
    {
        for (String candidate : names)
        {
            if (candidate != null && candidate.equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    private void recordFocus(@Nullable String name)
    {
        if (name == null || name.isEmpty()) return;

        int at = -1;
        for (int i = 0; i < this.focusHistory.length; i++)
        {
            if (name.equalsIgnoreCase(this.focusHistory[i])) { at = i; break; }
        }
        if (at == 0) return;

        String[] next = at >= 0 ? this.focusHistory : new String[this.focusHistory.length + 1];
        if (at < 0) System.arraycopy(this.focusHistory, 0, next, 1, this.focusHistory.length);
        else System.arraycopy(this.focusHistory, 0, next, 1, at);
        next[0] = name;
        this.focusHistory = next;
        this.dirty = true;
    }

    /**
     * Steps focus to the next cyclable bar, wrapping and skipping any bar that opted out.
     *
     * @return the newly focused bar, or null when no other cyclable bar exists
     */
    @Nullable
    public LoadoutBar cycleBar(int direction)
    {
        LoadoutBar[] bars = layout();
        if (bars.length == 0) return null;

        int current = barIndexOf(this.activeBar);
        // With nothing focused, start one behind the first bar so the first step lands on it.
        int from = current >= 0 ? current : -1;
        int step = direction < 0 ? -1 : 1;
        for (int i = 1; i <= bars.length; i++)
        {
            int at = Math.floorMod(from + step * i, bars.length);
            if (at == current) continue;
            LoadoutBar candidate = bars[at];
            if (!candidate.isCyclable()) continue;
            setActiveBar(candidate.name());
            return candidate;
        }
        return null;
    }

    /**
     * Steps focus around an explicit list of bars in the caller's order, ignoring layout order and
     * {@link LoadoutBar#isCyclable()}. Uninstalled names are skipped.
     *
     * @return the newly focused bar, or null when the list names no other reachable bar
     */
    @Nullable
    public LoadoutBar cycleBarWithin(@Nullable String[] names, int direction)
    {
        if (names == null || names.length == 0) return cycleBar(direction);

        // Not found (-1) starts one behind the first name, so the first press lands on the head.
        int current = -1;
        for (int i = 0; i < names.length; i++)
        {
            if (names[i] != null && names[i].equalsIgnoreCase(this.activeBar)) { current = i; break; }
        }

        int step = direction < 0 ? -1 : 1;
        int from = current >= 0 ? current : (step > 0 ? -1 : 0);
        for (int i = 1; i <= names.length; i++)
        {
            int at = Math.floorMod(from + step * i, names.length);
            if (at == current) continue;
            LoadoutBar candidate = bar(names[at]);
            if (candidate == null) continue;
            setActiveBar(candidate.name());
            return candidate;
        }
        return null;
    }

    /** The ability selected in the focused bar, or {@link AbilityKey#NONE}. */
    public AbilityKey selectedKey()
    {
        LoadoutBar bar = activeBar();
        return bar != null ? bar.selected() : AbilityKey.NONE;
    }

    /** {@link #selectedKey()} by name, or {@link LoadoutBar#EMPTY}. */
    public String selected() {
        return selectedKey().name();
    }

    /**
     * The selected slot index, or -1. Casts are filed by slot, so a release must name the same one.
     *
     * @param barName a bar to read regardless of focus, or null for the focused one
     */
    public int selectedSlot(@Nullable String barName)
    {
        LoadoutBar bar = barOrActive(barName);
        return bar != null ? bar.highlight() : -1;
    }

    /**
     * Moves a bar's selection to a slot. An input policy only: probes, NPCs and triggers address
     * slots without moving the cursor.
     *
     * @param barName a bar to select in regardless of focus, or null for the focused one
     * @return whether the selection actually moved
     */
    public boolean select(@Nullable String barName, int slot)
    {
        LoadoutBar bar = barOrActive(barName);
        if (bar == null) return false;

        // A deliberate select supersedes any lease and pending unselect; a press wanting a fresh
        // lease takes one right after (CastAbilityInteraction).
        clearLease();
        cancelDeferredDeselect();
        if (!bar.setHighlight(slot)) return false;
        this.dirty = true;
        return true;
    }

    /**
     * Puts the cursor back at the bar's resting position (none on a transient bar, slot 0 on one that
     * holds its selection), same as a released lease.
     *
     * @param barName a bar to clear regardless of focus, or null for the focused one
     * @return whether the cursor moved
     */
    public boolean deselect(@Nullable String barName)
    {
        LoadoutBar bar = barOrActive(barName);
        if (bar == null) return false;

        clearLease();
        cancelDeferredDeselect();
        if (!bar.releaseHighlight()) return false;
        this.dirty = true;
        return true;
    }

    // ======================== TRANSIENT SELECTION ========================
    /**
     * Marks the current selection as lasting only as long as the cast a press just started. Taken on
     * a transient bar for an ability with no other-button move ({@code ProgramRegistry.Compiled#bindsAnyOtherMove}).
     */
    public void leaseSelection(@Nullable String barName, int slot, long tick)
    {
        LoadoutBar bar = barOrActive(barName);
        if (bar == null || slot < 0) return;

        this.leaseBar = bar.name();
        this.leaseSlot = slot;
        this.leaseTick = tick;
    }

    public boolean hasLease() {
        return this.leaseSlot >= 0;
    }

    public int leaseSlot() {
        return this.leaseSlot;
    }

    /** A release never happens on this tick: the cast has not run yet. */
    public long leaseTick() {
        return this.leaseTick;
    }

    // ======================== DEFERRED UNSELECT ========================
    /**
     * Records an unselect that waits to see whether its tap joins a gesture. {@code LoadoutSystems.Release}
     * applies it after {@code dueTick} if the selection has not moved.
     *
     * @param dueTick press tick plus the track's repeat window
     */
    public void deferDeselect(@Nullable String barName, int slot, long dueTick)
    {
        LoadoutBar bar = barOrActive(barName);
        if (bar == null || slot < 0) return;

        this.deferredBar = bar.name();
        this.deferredSlot = slot;
        this.deferredTick = dueTick;
    }

    public boolean hasDeferredDeselect() {
        return this.deferredSlot >= 0;
    }

    public int deferredDeselectSlot() {
        return this.deferredSlot;
    }

    public long deferredDeselectTick() {
        return this.deferredTick;
    }

    public String deferredDeselectBar() {
        return this.deferredBar;
    }

    public void cancelDeferredDeselect()
    {
        this.deferredBar = "";
        this.deferredSlot = -1;
    }

    /** Drops a lease without touching the cursor. */
    public void clearLease()
    {
        this.leaseBar = "";
        this.leaseSlot = -1;
    }

    /** @return whether the cursor moved back to the bar's resting position */
    public boolean releaseLease()
    {
        LoadoutBar bar = bar(this.leaseBar);
        clearLease();
        if (bar == null || !bar.releaseHighlight()) return false;
        this.dirty = true;
        return true;
    }

    // ======================== RESOLUTION ========================
    /** The focused bar's ability at this slot; an index the bar cannot hold resolves to {@link LoadoutBar#EMPTY}. */
    public String abilityAt(int inputSlot) {
        return abilityAt(this.activeBar, inputSlot);
    }

    public String abilityAt(@Nullable String barName, int inputSlot) {
        return keyAt(barName, inputSlot).name();
    }

    /** The focused bar's ability at this slot, or {@link AbilityKey#NONE}. */
    public AbilityKey keyAt(int inputSlot) {
        return keyAt(this.activeBar, inputSlot);
    }

    public AbilityKey keyAt(@Nullable String barName, int inputSlot)
    {
        LoadoutBar bar = bar(barName);
        return bar != null ? bar.slot(inputSlot) : AbilityKey.NONE;
    }

    // ======================== EQUIPPED ========================
    /** Every equipped ability's interned index, sorted and de-duplicated; rebuilt only on change. */
    public int[] equipped()
    {
        int generation = ProgramRegistry.generation();
        long version = contentsVersion();
        if (this.equippedGeneration == generation && this.equippedVersion == version) return this.equipped;

        int total = 0;
        for (LoadoutBar bar : layout()) total += bar.capacity();

        int[] scratch = total == 0 ? NO_INTS : new int[total];
        int at = 0;
        for (LoadoutBar bar : layout())
        {
            int[] column = bar.interned();
            for (int index : column)
            {
                if (index != Names.UNKNOWN) scratch[at++] = index;
            }
        }
        Arrays.sort(scratch, 0, at);

        int unique = 0;
        for (int i = 0; i < at; i++)
        {
            if (i == 0 || scratch[i] != scratch[i - 1]) scratch[unique++] = scratch[i];
        }

        this.equipped = unique == 0 ? NO_INTS : Arrays.copyOf(scratch, unique);
        this.equippedGeneration = generation;
        this.equippedVersion = version;
        return this.equipped;
    }

    /**
     * The movement states the equipped abilities watch, as one mask; the gesture watcher skips an
     * entity answering 0. Short-circuits to 0 when no content declares a polled gesture.
     */
    public int armedGestureMask()
    {
        int watched = Gestures.watchedMask();
        if (watched == 0) return 0;

        int generation = ProgramRegistry.generation();
        long version = contentsVersion();
        if (this.armedGeneration == generation && this.armedVersion == version) return this.armedGestures;

        int mask = 0;
        for (LoadoutBar bar : layout())
        {
            for (int slot = 0; slot < bar.capacity(); slot++)
            {
                AbilityKey key = bar.slot(slot);
                if (key.isNone()) continue;

                ProgramRegistry.Compiled compiled = ProgramRegistry.of(key);
                if (compiled == null) continue;
                // Plus the conservative union of anything a mod could bind (no entity to ask here).
                mask |= Gestures.armedBy(compiled.binds())
                    | VariantRegistry.moddedGestureMask(compiled.abilityIndex());
            }
        }

        this.armedGestures = mask;
        this.armedGeneration = generation;
        this.armedVersion = version;
        return mask;
    }

    /** See {@link #equippedVersion}. */
    private long contentsVersion()
    {
        LoadoutBar[] bars = layout();
        long version = bars.length;
        for (LoadoutBar bar : bars) version += bar.contentsVersion();
        return version;
    }

    public boolean isEquipped(int abilityIndex)
    {
        if (abilityIndex == Names.UNKNOWN) return false;
        return Arrays.binarySearch(equipped(), abilityIndex) >= 0;
    }

    /** By key; also correct for an ability whose asset is not loaded (it has no index). */
    public boolean isEquipped(@Nullable AbilityKey key)
    {
        if (key == null || key.isNone()) return false;
        for (LoadoutBar bar : layout())
        {
            if (bar.contains(key)) return true;
        }
        return false;
    }

    public boolean isEquipped(@Nullable String abilityId) {
        return isEquipped(AbilityKey.find(abilityId));
    }

    /** Where the ability is equipped, as {@code "Bar/slot"} strings; empty when nowhere. */
    public String[] whereEquipped(@Nullable String abilityId) {
        return whereEquipped(AbilityKey.find(abilityId));
    }

    public String[] whereEquipped(@Nullable AbilityKey key)
    {
        if (key == null || key.isNone()) return new String[0];

        String[] found = new String[0];
        for (LoadoutBar bar : layout())
        {
            for (int slot = 0; slot < bar.capacity(); slot++)
            {
                if (bar.slot(slot) != key) continue;
                found = Arrays.copyOf(found, found.length + 1);
                found[found.length - 1] = bar.name() + "/" + slot;
            }
        }
        return found;
    }

    /**
     * Empties every slot holding the ability. Not called by unlearn: a dangling slot resolves to nothing.
     *
     * @return how many slots were emptied
     */
    public int unequipEverywhere(@Nullable AbilityKey key)
    {
        int removed = 0;
        for (LoadoutBar bar : layout()) removed += bar.remove(key);
        if (removed > 0) markEquippedStale();
        return removed;
    }

    public int unequipEverywhere(@Nullable String abilityId) {
        return unequipEverywhere(AbilityKey.find(abilityId));
    }

    /**
     * @param barName the bar, or null/empty for the focused one
     * @return the ability that came off, or null when the slot was empty or the bar unknown
     */
    @Nullable
    public String unequip(@Nullable String barName, int slotIndex)
    {
        LoadoutBar bar = barOrActive(barName);
        if (bar == null) return null;

        AbilityKey was = bar.slot(slotIndex);
        if (was.isNone() || !bar.clearSlot(slotIndex)) return null;

        markEquippedStale();
        return was.name();
    }

    // ======================== CHANGE TRACKING ========================
    public boolean isDirty()
    {
        if (this.dirty) return true;
        return anyBarDirty();
    }

    public void clearDirty()
    {
        this.dirty = false;
        for (LoadoutBar bar : layout()) bar.clearDirty();
    }

    /** Requests a repaint for a change outside the loadout (e.g. a two-stage kit opening its move page). */
    public void markDirty() {
        this.dirty = true;
    }

    private boolean anyBarDirty()
    {
        for (LoadoutBar bar : layout())
        {
            if (bar.isDirty()) return true;
        }
        return false;
    }

    /** For changes that bypass the bar setters (which already bump the version). */
    public void markEquippedStale() {
        this.equippedVersion = -1L;
    }

    @Override
    public Component<EntityStore> clone()
    {
        AbilityLoadoutComponent copy = new AbilityLoadoutComponent();
        copy.bars = this.bars.length == 0 ? LoadoutBar.EMPTY_ARRAY : new LoadoutBar[this.bars.length];
        for (int i = 0; i < this.bars.length; i++)
            copy.bars[i] = this.bars[i].copy();

        copy.activeBar = this.activeBar;
        copy.focusHistory = this.focusHistory.length == 0 ? NO_IDS : this.focusHistory.clone();
        return copy;
    }

    // ======================== PERSISTENCE ========================
    // One document per bar, by name, so a decoded loadout reconciles against whatever layout is installed.
    private LoadoutBar[] savedBars() {
        return this.bars.length == 0 ? null : this.bars;
    }

    private void setSavedBars(@Nullable LoadoutBar[] value)
    {
        this.bars = value != null ? value : LoadoutBar.EMPTY_ARRAY;
        this.dirty = true;
        markEquippedStale();
    }

    public static final BuilderCodec<AbilityLoadoutComponent> CODEC = BuilderCodec
        .builder(AbilityLoadoutComponent.class, AbilityLoadoutComponent::new)
        .append(new KeyedCodec<>("Bars", new ArrayCodec<>(LoadoutBar.CODEC, LoadoutBar[]::new)),
            AbilityLoadoutComponent::setSavedBars, AbilityLoadoutComponent::savedBars)
        .documentation("Each bar's equipped ability ids and cursor, by name. The layout itself comes from the installed LoadoutAssets.").add()
        .append(new KeyedCodec<>("ActiveBar", Codec.STRING),
            (l, v) -> l.activeBar = v != null ? v : "",
            l -> l.activeBar.isEmpty() ? null : l.activeBar)
        .documentation("The focused bar, by name.").add()
        .append(new KeyedCodec<>("FocusHistory", Codec.STRING_ARRAY),
            (l, v) -> l.focusHistory = v != null ? v : NO_IDS,
            l -> l.focusHistory.length == 0 ? null : l.focusHistory)
        .documentation("Bars in most-recently-focused order, newest first. What SetLoadout's Restore reads to put an "
            + "item back on the bar its own key last cycled to.").add()
        .build();
}
