package me.antir.abilityframework.builtin.ability3.component;

import me.antir.abilityframework.builtin.ability3.codec.SchemaMigration;
import me.antir.abilityframework.builtin.ability3.codec.SchemaVersions;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.data.LoadoutBar;

import java.util.Arrays;

/**
 * Named loadout bars over the learned-ability table: each {@link LoadoutBar} has a fixed
 * capacity and an accepted-tag filter (engine interned tags — an ability's
 * "Tags" decide which bars it can be slotted into), each bar slot stores an
 * ability slot index (int), and one bar + one highlight are the active selection —
 * what the Ability Focus item cycles and casts.
 *
 * <p>The bar capacities/filters/flags are code-defined, but on disk each bar's NAME and
 * its contents ARE serialized (a self-describing save). This is what lets several plugins
 * share one loadout component: each installs its own bars {@link #addLayout ADDITIVELY}
 * (append-by-name, never overwrite), in any order, and a rejoin's persisted contents land
 * back in the matching bar regardless of who installs first. The framework's Slots/Combat
 * prototypes coexist with a host mod's own bars without clobbering them.
 *
 * <p>The name strings live ONLY on disk / in the codec: {@code afterDecode} rebuilds the
 * bars from the saved names (resolving the active bar's name to an index) and then
 * discards the string scratch, so at runtime the loadout is purely int-indexed. A consumer
 * later {@link #addLayout}s its real bar definitions, which reconcile with the decoded
 * placeholders by name (keeping the persisted slots, applying the real capacity/filter).
 *
 * <p>Pre-name-keyed saves (a flat positional {@code "Loadout"} array + index-based
 * {@code "ActiveLoadout"}/{@code "Highlights"}) and pre-rework v1 saves (ability id strings
 * under {@code "Slots"}/{@code "Active"}) decode as fallbacks and migrate on the next save.
 */
public class AbilityLoadout implements Component<EntityStore>
{
    public static final int EMPTY = LoadoutBar.EMPTY;
    public static final int DEFAULT_SLOT_COUNT = 5;
    /** Bar separator inside a flat persisted slot array. */
    private static final int SEPARATOR = -2;
    private static final int[] NO_DROPS = new int[0];

    public enum SlotResult
    {
        OK,
        /** Bar or bar-slot index out of range. */
        BAD_SLOT,
        /** The book slot is out of range (ability not learned). */
        NOT_LEARNED,
        /** The ability is learned but currently locked by the unlock layer. */
        LOCKED,
        /** The ability's tags don't intersect the bar's accepted tags. */
        NOT_ACCEPTED,
        /** The bar is unique and already holds this ability in another slot. */
        DUPLICATE
    }

    public static final BuilderCodec<AbilityLoadout> CODEC;

    /**
     * The schema chain for saved loadouts. This component carries THREE generations of shape at
     * once — the current name-keyed bars, the positional {@code Loadout}/{@code ActiveLoadout}
     * form, and the original single-bar {@code Slots}/{@code Active} id form — each detected by
     * sniffing which keys happen to be present.
     *
     * <p>The conversions themselves stay exactly where they are ({@code afterDecode} and
     * {@link #migrateLegacy}, which are proven and defer id resolution until a book is available).
     * What the v0→v1 hop adds is VISIBILITY: it records which generation each loaded document
     * actually was, so the question "is any old-format data still out there?" has an answer.
     * Without it, the legacy keys can never be safely deleted — nobody knows if they are still
     * carrying anyone's bars.
     */
    private static final SchemaMigration<AbilityLoadout> MIGRATIONS =
        SchemaMigration.<AbilityLoadout>of("AbilityLoadout", SchemaVersions.LOADOUT_CURRENT)
            .step(SchemaVersions.LEGACY_UNVERSIONED, (loadout, report) ->
            {
                if (loadout.legacyIds != null)
                    report.note("single-bar id form (Slots/Active) — resolves against the book on first access");
                else if (loadout.legacySlots != null)
                    report.note("positional form (Loadout/ActiveLoadout/Highlights)");
                else if (loadout.decodedNames == null || loadout.decodedNames.length == 0)
                    report.note("no loadout data — defaults to the installed layout");
            })
            .build();

    private LoadoutBar[] bars = new LoadoutBar[0];
    private int activeBar;
    private int[] highlights = new int[0];
    // Bar to hand focus back to when a pushBar'd (temporary) bar is removed while still
    // active; -1 when none. The layout (and thus any pushed bar) is session-only, so
    // this is never serialized.
    private int returnBar = -1;
    /**
     * Set by every write that changes the LAYOUT or the SELECTION (bars added/removed/resized, active
     * bar, highlight). Slot-content changes are flagged one level down, on the {@link LoadoutBar}
     * itself, because callers mutate live bars directly — {@link #isDirty()} ORs the two. Cleared by
     * the loadout watcher after it has diffed and notified {@code LoadoutSync}; never serialized, and
     * a fresh or freshly-decoded component starts dirty so the watcher's first pass snapshots it.
     */
    private transient boolean dirty = true;

    // ---- Decode scratch ONLY (the self-describing name form) — consumed + discarded by afterDecode() ----
    // No name string survives as runtime state: afterDecode() turns these into int-indexed bars and nulls them.
    private transient String[] decodedNames;
    private transient int[] decodedSlots;       // flat, SEPARATOR-delimited, parallel to decodedNames
    private transient int[] decodedHighlights;  // per bar, parallel to decodedNames
    private transient String decodedActiveName;

    // ---- Legacy positional fields (pre-name-keyed saves; pure ints) — decoded so old keys round-trip on an
    //      untouched component, but NOT replayed into bars (migrating positional data across a now-additive,
    //      multi-plugin layout would land it in the wrong bars). Old loadouts re-slot once, then save as names.
    private int[] legacySlots;
    private Integer legacyActiveBar;
    private int[] legacyHighlights;
    // ---- Legacy v1 save data (ability id strings) — resolved by migrateLegacy(book) ----
    private String[] legacyIds;
    private int legacyActive = -1;

    public static ComponentType<EntityStore, AbilityLoadout> getComponentType() {
        return AbilitiesModule.abilityLoadoutType();
    }

    /** True once a layout is present (installed by a consumer, decoded from a save, or the lazy default). */
    public boolean hasLayout() {
        return bars.length > 0;
    }

    /**
     * Whether anything about this loadout changed since the watcher last {@link #clearDirty cleared} it —
     * layout/active-bar/highlight (this component's own flag) or any bar's contents (the bar's flag, set
     * even when a caller mutated the bar object directly). A pure read: never installs the lazy default,
     * so it is safe from a ticking system.
     */
    public boolean isDirty()
    {
        if (dirty) return true;
        for (LoadoutBar bar : bars)
            if (bar.isDirty()) return true;

        return false;
    }

    /** Clears this component's and every bar's change flag; for the loadout watcher only. */
    public void clearDirty()
    {
        dirty = false;
        for (LoadoutBar bar : bars)
            bar.clearDirty();
    }

    /**
     * Installs bars ADDITIVELY (by name): a bar whose name is already present is reconciled — the caller's
     * real definition (capacity/filter/flags) takes over while the existing/persisted slots carry across —
     * and a bar whose name is new is appended. Existing bars other plugins added are never touched. This is
     * the method consumers use to share one loadout component without overwriting each other; prefer it over
     * {@link #setLayout}.
     */
    public void addLayout(LoadoutBar[] layout)
    {
        if (layout == null || layout.length == 0) return;
        dropLazyDefault();
        for (LoadoutBar real : layout)
        {
            if (real == null) continue;
            int at = indexOfBar(real.name());
            if (at < 0)
            {
                appendBar(real);
                continue;
            }
            LoadoutBar existing = bars[at];
            if (existing == real) continue;
            // Carry the persisted/runtime slots into the caller's real bar, then swap it in at the same index
            // (so the highlight and active-bar cursor stay valid).
            for (int s = 0; s < existing.capacity() && s < real.capacity(); s++)
            {
                int v = existing.slot(s);
                if (v != EMPTY) real.setSlot(s, v);
            }
            bars[at] = real;
            highlights[at] = clampHighlight(at, highlights[at]);
            dirty = true;
        }
    }

    /**
     * OVERWRITES the layout with exactly {@code layout} (drops every current bar first). Only for a
     * sole-owner component — it clobbers bars other plugins share. Prefer {@link #addLayout}.
     */
    public void setLayout(LoadoutBar[] layout)
    {
        bars = new LoadoutBar[0];
        highlights = new int[0];
        activeBar = 0;
        dirty = true;
        addLayout(layout);
    }

    private void ensureLayout()
    {
        // The lazy fallback bar installs the moment anything touches the loadout before a consumer adds its
        // real bars. It is EMPTY and holds no persisted data (that stays for the real bars); a real
        // addLayout() drops it wholesale via dropLazyDefault(). Without it, accessors on a brand-new
        // component would NPE.
        if (!hasLayout())
        {
            bars = new LoadoutBar[] { new LoadoutBar("Default", DEFAULT_SLOT_COUNT) };
            highlights = new int[1];
            activeBar = 0;
            dirty = true;
        }
    }

    /** Removes the lazily-installed empty "Default" bar when a real layout arrives, so it never lingers as bar 0. */
    private void dropLazyDefault()
    {
        if (bars.length == 1 && "Default".equals(bars[0].name()) && bars[0].occupiedCount() == 0)
        {
            bars = new LoadoutBar[0];
            highlights = new int[0];
            activeBar = 0;
            dirty = true;
        }
    }

    private void appendBar(LoadoutBar bar)
    {
        int index = bars.length;
        bars = Arrays.copyOf(bars, index + 1);
        bars[index] = bar;
        highlights = Arrays.copyOf(highlights, index + 1);
        highlights[index] = 0;
        dirty = true;
    }

    /** Bar index by exact name WITHOUT triggering the lazy default (used during install). */
    private int indexOfBar(String name)
    {
        for (int i = 0; i < bars.length; i++)
            if (bars[i].name().equals(name)) return i;
        return -1;
    }

    /**
     * Post-decode: rebuild the int-indexed bars from the self-describing save (names + slots), resolve the
     * active bar's name to an index, then discard the string scratch so no name persists as runtime state.
     * A consumer's later {@link #addLayout} reconciles these placeholder bars with its real definitions.
     */
    private void afterDecode()
    {
        if (decodedNames != null && decodedNames.length > 0)
        {
            int count = decodedNames.length;
            LoadoutBar[] built = new LoadoutBar[count];
            int[] builtHighlights = new int[count];
            int bar = 0;
            int start = 0;
            int[] slots = decodedSlots != null ? decodedSlots : new int[0];
            for (int i = 0; i <= slots.length && bar < count; i++)
            {
                if (i == slots.length || slots[i] == SEPARATOR)
                {
                    int len = i - start;
                    LoadoutBar b = new LoadoutBar(decodedNames[bar], Math.max(1, len));
                    for (int s = 0; s < len; s++) b.setSlot(s, slots[start + s]);
                    built[bar] = b;
                    bar++;
                    start = i + 1;
                }
            }
            // Names with no slot segment (trailing empty bars) still get a placeholder.
            for (; bar < count; bar++) built[bar] = new LoadoutBar(decodedNames[bar], DEFAULT_SLOT_COUNT);

            bars = built;
            highlights = builtHighlights;
            activeBar = 0;
            for (int i = 0; i < bars.length; i++)
            {
                int h = (decodedHighlights != null && i < decodedHighlights.length) ? decodedHighlights[i] : 0;
                highlights[i] = clampHighlight(i, h);
            }
            if (decodedActiveName != null && !decodedActiveName.isEmpty())
            {
                int idx = indexOfBar(decodedActiveName);
                if (idx >= 0) activeBar = idx;
            }
        }
        decodedNames = null;
        decodedSlots = null;
        decodedHighlights = null;
        decodedActiveName = null;
    }

    // ======================== BARS ========================
    public int barCount()
    {
        ensureLayout();
        return bars.length;
    }

    public LoadoutBar bar(int index)
    {
        ensureLayout();
        return bars[Math.max(0, Math.min(index, bars.length - 1))];
    }

    public LoadoutBar activeBar()
    {
        ensureLayout();
        return bars[activeBar];
    }

    public int activeBarIndex() {
        return activeBar;
    }

    public void setActiveBar(int index)
    {
        ensureLayout();
        if (index >= 0 && index < bars.length && index != activeBar)
        {
            activeBar = index;
            dirty = true;
        }
    }

    /** Steps to the next bar that has anything slotted; stays put when none do. */
    public void cycleBar()
    {
        ensureLayout();
        for (int i = 1; i <= bars.length; i++)
        {
            int next = (activeBar + i) % bars.length;
            if (bars[next].occupiedCount() > 0)
            {
                activeBar = next;
                dirty = true;
                return;
            }
        }
    }

    /**
     * Appends a bar to the layout at runtime and returns its index — for transient kits
     * like a domain-granted bar. A bar added here is session-only; pair with {@link #removeBarByName}.
     */
    public int addBar(LoadoutBar bar)
    {
        ensureLayout();
        int index = bars.length;
        appendBar(bar);
        return index;
    }

    /**
     * {@link #addBar} + focus: appends a runtime bar, makes it the ACTIVE bar, and
     * remembers the bar that was active before. {@link #removeBarByName} hands focus
     * back to that bar automatically — but only when the pushed bar is still the active
     * one at removal; a player who cycled away in the meantime keeps their selection.
     * For transient kits (domain grants, bench minigames) that hijack the ability keys
     * and must return them when they end. A second push before the first bar is removed
     * overwrites the remembered bar.
     */
    public int pushBar(LoadoutBar bar)
    {
        int index = addBar(bar);
        returnBar = activeBar;
        activeBar = index;
        dirty = true;
        return index;
    }

    /**
     * Grows or shrinks bar {@code barIndex} to {@code newCapacity} (min 1) at runtime,
     * keeping the slot contents that still fit: a shrink drops the tail beyond the new
     * capacity (those abilities unequip), a grow appends empty slots, and that bar's
     * highlight re-clamps into range. Returns the non-empty book slots dropped by a
     * shrink so callers can react (e.g. reset progression) — empty when growing,
     * unchanged, or when {@code barIndex} is out of range.
     */
    public int[] resizeBar(int barIndex, int newCapacity)
    {
        ensureLayout();
        if (barIndex < 0 || barIndex >= bars.length) return NO_DROPS;
        int[] dropped = bars[barIndex].resize(newCapacity);
        highlights[barIndex] = clampHighlight(barIndex, highlights[barIndex]);
        dirty = true;
        return dropped;
    }

    /** {@link #resizeBar(int, int)} addressing the bar by its exact name; empty drops if no such bar. */
    public int[] resizeBar(String name, int newCapacity)
    {
        return resizeBar(barIndexByName(name), newCapacity);
    }

    /** The index of the bar with this exact name, or -1. */
    public int barIndexByName(String name)
    {
        ensureLayout();
        return indexOfBar(name);
    }

    /**
     * Removes a runtime-added bar by name and fixes the active-bar cursor: when the
     * removed bar was the active one, focus returns to the bar remembered by
     * {@link #pushBar} (or the first cyclable bar when none — never stranding the
     * selection on a code-managed, non-cyclable bar). @return true if one was removed.
     */
    public boolean removeBarByName(String name)
    {
        int index = barIndexByName(name);
        if (index < 0) return false;
        LoadoutBar[] nextBars = new LoadoutBar[bars.length - 1];
        int[] nextHighlights = new int[highlights.length - 1];
        for (int i = 0, j = 0; i < bars.length; i++)
        {
            if (i == index) continue;
            nextBars[j] = bars[i];
            nextHighlights[j] = highlights[i];
            j++;
        }
        bars = nextBars;
        highlights = nextHighlights;
        if (returnBar > index) returnBar--;
        else if (returnBar == index) returnBar = -1;
        if (activeBar == index)
        {
            activeBar = returnBar >= 0 ? returnBar : firstCyclableBar();
            returnBar = -1;
        }
        else if (activeBar > index) activeBar--;
        if (activeBar >= bars.length) activeBar = Math.max(0, bars.length - 1);
        dirty = true;
        return true;
    }

    /** The first cyclable bar (fallback focus when no pushed-bar return target exists), or 0. */
    private int firstCyclableBar()
    {
        for (int i = 0; i < bars.length; i++)
            if (bars[i].isCyclable()) return i;
        return 0;
    }

    // ======================== SELECTION ========================
    /** The highlighted slot index within the active bar. */
    public int highlight()
    {
        ensureLayout();
        return highlights[activeBar];
    }

    public void setHighlight(int index)
    {
        ensureLayout();
        if (index >= 0 && index < bars[activeBar].capacity() && highlights[activeBar] != index) {
            highlights[activeBar] = index;
            dirty = true;
        }
    }

    /**
     * Clears the active bar's selection (highlight = {@link #EMPTY}) — the "nothing selected" state.
     * {@link #selectedBookSlot}/{@link #selectedAbilityId} then yield EMPTY/"" (a -1 highlight reads as
     * an empty slot via {@link LoadoutBar#slot}), so slot-driven buttons cast nothing until a slot is
     * re-selected. Used by the toggle-select prototype (tap a held-item button to de-select it).
     */
    public void clearHighlight()
    {
        ensureLayout();
        if (highlights[activeBar] == EMPTY) return;
        highlights[activeBar] = EMPTY;
        dirty = true;
    }

    /** The book slot behind the active selection, or {@link #EMPTY}. */
    public int selectedBookSlot()
    {
        ensureLayout();
        return bars[activeBar].slot(highlights[activeBar]);
    }

    // ======================== SCOPE QUERIES (read-only) ========================
    // Trigger "Scope" reads these on the dispatch hot path, so unlike their siblings above they
    // never call ensureLayout() — installing the lazy default bar from a ticking system would be
    // a write on a read path (and can race a parallel poller). No layout simply answers "no".
    /** {@link #barCount()} without installing the lazy default bar (0 = no layout yet). */
    public int barCountOrZero() {
        return bars.length;
    }

    /** {@link #bar(int)} without installing the lazy default bar; null when out of range. */
    public LoadoutBar barOrNull(int index) {
        return index >= 0 && index < bars.length ? bars[index] : null;
    }

    /** {@link #highlight()} without installing the lazy default bar. */
    public int highlightOrEmpty()
    {
        if (activeBar < 0 || activeBar >= highlights.length) return EMPTY;
        return highlights[activeBar];
    }

    /** {@link #selectedBookSlot()} without installing the lazy default bar. */
    public int selectedBookSlotOrEmpty()
    {
        if (!hasLayout() || activeBar < 0 || activeBar >= bars.length) return EMPTY;
        return bars[activeBar].slot(highlights[activeBar]);
    }

    /** True when {@code bookSlot} sits in ANY bar — "is this ability equipped at all". */
    public boolean isSlotted(int bookSlot)
    {
        if (bookSlot < 0) return false;
        for (LoadoutBar bar : bars)
            if (bar.contains(bookSlot)) return true;

        return false;
    }

    /** True when {@code bookSlot} sits in the NAMED bar; an unknown bar name is false, never a throw. */
    public boolean isInBar(String barName, int bookSlot)
    {
        if (bookSlot < 0 || barName == null || barName.isEmpty()) return false;
        for (LoadoutBar bar : bars)
            if (bar.name().equalsIgnoreCase(barName)) return bar.contains(bookSlot);

        return false;
    }

    /** The book slot behind the NAMED bar's highlight, or {@link #EMPTY} (unknown bar / no selection). */
    public int selectedBookSlot(String barName)
    {
        ensureLayout();
        int barIndex = barIndexByName(barName);
        return barIndex < 0 ? EMPTY : bars[barIndex].slot(highlights[barIndex]);
    }

    /** The highlighted slot index within the NAMED bar, or {@link #EMPTY} (unknown bar). */
    public int highlightOf(String barName)
    {
        ensureLayout();
        int barIndex = barIndexByName(barName);
        return barIndex < 0 ? EMPTY : highlights[barIndex];
    }

    /** Sets the NAMED bar's highlight (bar-addressed sibling of {@link #setHighlight(int)}); no-op for an
     *  unknown bar or an out-of-range slot. */
    public void setHighlight(String barName, int index)
    {
        ensureLayout();
        int barIndex = barIndexByName(barName);
        if (barIndex < 0) return;
        if (index >= 0 && index < bars[barIndex].capacity() && highlights[barIndex] != index)
        {
            highlights[barIndex] = index;
            dirty = true;
        }
    }

    // ======================== id resolution ========================
    //
    // A loadout stores SLOT INDEXES, so resolving one to an ability id needs the id table —
    // {@link AbilitySlots}, reached through {@link AbilityBooks}.

    /** Resolves legacy v1 save data (ability id strings) into bar 0. Idempotent once migrated. */
    public void migrateLegacy(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref)
    {
        if (legacyIds == null) return;

        ensureLayout();
        LoadoutBar bar = bars[0];
        for (int i = 0; i < Math.min(legacyIds.length, bar.capacity()); i++)
        {
            String id = legacyIds[i];
            if (id != null && !id.isEmpty())
            {
                int bookSlot = AbilityBooks.slotOf(access, ref, id);
                if (bookSlot >= 0) bar.setSlot(i, bookSlot);
            }
        }
        if (legacyActive >= 0)
        {
            highlights[0] = clampHighlight(0, legacyActive);
            dirty = true;
        }
        legacyIds = null;
        legacyActive = -1;
    }

    /**
     * The ability id at slot {@code slotIndex} of the ACTIVE bar, or "" (cast nothing). A slot index
     * the active bar cannot hold yields "" — no fall-back to slot 0, so a weapon button bound to a
     * slot the bar does not have does nothing rather than firing slot 0.
     */
    public String abilityIdAtSlot(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, int slotIndex)
    {
        ensureLayout();
        migrateLegacy(access, ref);
        LoadoutBar bar = bars[activeBar];
        if (slotIndex < 0 || slotIndex >= bar.capacity()) return "";
        return idAt(access, ref, bar.slot(slotIndex));
    }

    /**
     * The ability id at slot {@code slotIndex} of the NAMED bar, for buttons that must read a specific
     * bar regardless of the active selection. An unknown bar name yields "".
     */
    public String abilityIdAtSlot(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                  String barName, int slotIndex)
    {
        ensureLayout();
        migrateLegacy(access, ref);
        int barIndex = barIndexByName(barName);
        if (barIndex < 0) return "";
        LoadoutBar bar = bars[barIndex];
        if (slotIndex < 0 || slotIndex >= bar.capacity()) return "";
        return idAt(access, ref, bar.slot(slotIndex));
    }

    /** The ability id behind the active selection, or "" (empty/dangling selection). */
    public String selectedAbilityId(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref)
    {
        migrateLegacy(access, ref);
        return idAt(access, ref, selectedBookSlot());
    }

    /** The ability id behind the NAMED bar's highlight, or "". */
    public String selectedAbilityId(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String barName)
    {
        migrateLegacy(access, ref);
        return idAt(access, ref, selectedBookSlot(barName));
    }

    /** A stored slot index resolved against the id table; "" when it addresses nothing. */
    private static String idAt(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, int bookSlot)
    {
        String id = bookSlot >= 0 ? AbilityBooks.abilityId(access, ref, bookSlot) : null;
        return id != null ? id : "";
    }

    /**
     * Steps the active bar to the next (or previous, {@code direction < 0}) CYCLABLE bar,
     * wrapping and skipping any bar that opted out via {@link LoadoutBar#isCyclable()}
     * (e.g. an XP/focus bar you don't want the weapon's loadout-cycle to land on).
     *
     * @return the new active bar index, or -1 when no other cyclable bar exists (active
     *         bar left unchanged).
     */
    public int cycleLoadout(int direction)
    {
        ensureLayout();
        int step = direction < 0 ? -1 : 1;
        for (int i = 1; i <= bars.length; i++)
        {
            int candidate = Math.floorMod(activeBar + step * i, bars.length);
            if (candidate == activeBar) continue;
            if (bars[candidate].isCyclable())
            {
                activeBar = candidate;
                dirty = true;
                return candidate;
            }
        }
        return -1;
    }

    /**
     * Moves the highlight to the next filled slot of the active bar in {@code direction}
     * (+1/-1), wrapping.
     *
     * @return the new highlight, or -1 when the bar holds nothing (highlight unchanged).
     */
    public int cycle(int direction)
    {
        ensureLayout();
        LoadoutBar bar = bars[activeBar];
        int step = direction < 0 ? -1 : 1;
        for (int i = 1; i <= bar.capacity(); i++) {
            int candidate = Math.floorMod(highlights[activeBar] + step * i, bar.capacity());
            if (bar.slot(candidate) != EMPTY) {
                if (highlights[activeBar] != candidate) dirty = true;
                highlights[activeBar] = candidate;
                return candidate;
            }
        }
        return -1;
    }

    /** Whether every bar is completely empty. */
    public boolean isEmpty()
    {
        ensureLayout();
        for (LoadoutBar bar : bars) {
            if (bar.occupiedCount() > 0) {
                return false;
            }
        }
        return true;
    }

    // ======================== SLOTTING ========================
    /**
     * Slots a learned ability (by its slot index) into a bar, enforcing the bar's
     * accepted-tag filter against the ability's compiled "Tags". An ability with
     * a missing program counts as untagged (only open bars take it).
     */
    public SlotResult trySlot(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                              int barIndex, int slotIndex, int bookSlot)
    {
        ensureLayout();
        if (barIndex < 0 || barIndex >= bars.length) {
            return SlotResult.BAD_SLOT;
        }
        LoadoutBar bar = bars[barIndex];
        if (slotIndex < 0 || slotIndex >= bar.capacity()) {
            return SlotResult.BAD_SLOT;
        }
        String abilityId = bookSlot >= 0 ? AbilityBooks.abilityId(access, ref, bookSlot) : null;
        if (abilityId == null) {
            return SlotResult.NOT_LEARNED;
        }
        AbilityProgram program = AbilityBooks.program(access, ref, bookSlot, AbilityDefinitions.generation());
        // The old FLAG_STATE_LOCKED bit, computed at its source (B4). Asked through AbilityBooks
        // rather than off an AbilityStates the caller fetched itself: the component is attached
        // lazily (only once some gate is MET), so a `states != null &&` guard here silently waived
        // the check for exactly the characters it exists to stop — one who has unlocked nothing yet
        // could slot every locked ability they had been granted.
        if (!AbilityBooks.isCurrentStateUsable(access, ref, abilityId, program)) {
            return SlotResult.LOCKED;
        }
        IntSet abilityTags = program != null ? program.tagSet : IntSets.EMPTY_SET;
        if (!bar.canAccept(abilityTags)) {
            return SlotResult.NOT_ACCEPTED;
        }
        // A unique bar refuses the same ability in two slots (placing it back in its own slot is fine).
        if (bar.isUnique() && bar.slot(slotIndex) != bookSlot && bar.contains(bookSlot)) {
            return SlotResult.DUPLICATE;
        }
        bar.setSlot(slotIndex, bookSlot);
        return SlotResult.OK;
    }

    /**
     * Writes a book slot into a bar slot WITHOUT the {@link #trySlot} checks (no tag filter, no
     * learned/locked test, no uniqueness) — for code-managed bars whose contents the owning system
     * decides: a weapon moveset bar, a domain-granted kit. Player-facing slotting should go through
     * {@link #trySlot} so the bar's filter still applies.
     *
     * <p>Prefer this over {@code loadout.bar(i).setSlot(...)}: this component is the one everything
     * holds and the one that owns change notification, so routing writes through it keeps the
     * {@code LoadoutSync} seam correct by construction rather than by the bar-level backstop.
     */
    public void setSlot(int barIndex, int slotIndex, int bookSlot)
    {
        ensureLayout();
        if (barIndex >= 0 && barIndex < bars.length)
            bars[barIndex].setSlot(slotIndex, bookSlot);
    }

    public void clearSlot(int barIndex, int slotIndex)
    {
        ensureLayout();
        if (barIndex >= 0 && barIndex < bars.length)
            bars[barIndex].clearSlot(slotIndex);
    }

    /** Empties every slot of a bar (no-op for an out-of-range index). */
    public void clearBar(int barIndex)
    {
        ensureLayout();
        if (barIndex >= 0 && barIndex < bars.length)
            bars[barIndex].clearAll();
    }

    /** {@link #clearBar(int)} addressing the bar by its exact name; no-op if no such bar. */
    public void clearBar(String barName)
    {
        clearBar(barIndexByName(barName));
    }

    /**
     * Fix-up for a forgotten ability: every bar drops references to the
     * removed slot and shifts the ones above it down (the book compacts). Call sites
     * should unlearn through {@code AbilityApi.unlearn}, which does this.
     */
    public void onBookSlotRemoved(int bookSlot)
    {
        ensureLayout();
        for (LoadoutBar bar : bars)
            bar.onBookSlotRemoved(bookSlot);
    }

    // ======================== SERIALIZATION ========================
    /** The live bar names, in bar order (parallel to {@link #liveSlots()}) — encode-only. */
    private String[] liveBarNames()
    {
        String[] names = new String[bars.length];
        for (int i = 0; i < bars.length; i++) names[i] = bars[i].name();
        return names;
    }

    /** The live bar contents as a flat array, {@link #SEPARATOR} between bars (parallel to {@link #liveBarNames()}). */
    private int[] liveSlots()
    {
        int total = bars.length - 1;
        for (LoadoutBar bar : bars) total += bar.capacity();

        int[] result = new int[Math.max(0, total)];
        int at = 0;
        for (int b = 0; b < bars.length; b++)
        {
            for (int s = 0; s < bars[b].capacity(); s++)
                result[at++] = bars[b].slot(s);

            if (b < bars.length - 1)
                result[at++] = SEPARATOR;
        }
        return result;
    }

    /** The active bar's NAME, or "" — the persisted active-bar key (the runtime side stays an int index). */
    private String activeBarName()
    {
        return bars.length > 0 && activeBar >= 0 && activeBar < bars.length ? bars[activeBar].name() : "";
    }

    private int clampHighlight(int barIndex, int value)
    {
        return Math.max(0, Math.min(value, bars[barIndex].capacity() - 1));
    }

    @Override
    public Component<EntityStore> clone()
    {
        AbilityLoadout copy = new AbilityLoadout();
        copy.bars = new LoadoutBar[bars.length];
        for (int i = 0; i < bars.length; i++)
            copy.bars[i] = bars[i].copy();

        copy.activeBar = activeBar;
        copy.returnBar = returnBar;
        copy.highlights = highlights.clone();

        copy.legacySlots = legacySlots != null ? legacySlots.clone() : null;
        copy.legacyActiveBar = legacyActiveBar;
        copy.legacyHighlights = legacyHighlights != null ? legacyHighlights.clone() : null;
        copy.legacyIds = legacyIds != null ? legacyIds.clone() : null;
        copy.legacyActive = legacyActive;
        return copy;
    }

    static
    {
        CODEC = BuilderCodec.builder(AbilityLoadout.class, AbilityLoadout::new)
                // Min stays 0 forever — pre-versioning saves have no Version key (SchemaVersions).
                .versioned()
                .codecVersion(SchemaVersions.LOADOUT_MIN, SchemaVersions.LOADOUT_CURRENT)
                // Self-describing name form (the current save layout): bar names + a flat SEPARATOR-delimited
                // slot array parallel to them, per-bar highlights, and the active bar BY NAME. Encode reads
                // these off the live (int-indexed) bars; decode stashes them as scratch and afterDecode()
                // rebuilds the bars and resolves the active name to an index, discarding the strings.
                .append(new KeyedCodec<>("LoadoutBars", Codec.STRING_ARRAY),
                        (l, v) -> l.decodedNames = v,
                        l -> l.hasLayout() ? l.liveBarNames() : new String[0])
                .documentation("Bar names in order; contents persist per name so plugins can share one loadout.").add()
                .append(new KeyedCodec<>("LoadoutSlots", Codec.INT_ARRAY),
                        (l, v) -> l.decodedSlots = v,
                        l -> l.hasLayout() ? l.liveSlots() : new int[0])
                .documentation("Flat book-slot indices per bar, -2 separating bars, parallel to LoadoutBars.").add()
                .append(new KeyedCodec<>("LoadoutHighlights", Codec.INT_ARRAY),
                        (l, v) -> l.decodedHighlights = v,
                        l -> l.hasLayout() ? l.highlights : new int[0])
                .documentation("Highlighted slot per bar, parallel to LoadoutBars.").add()
                .append(new KeyedCodec<>("ActiveLoadoutBar", Codec.STRING),
                        (l, v) -> l.decodedActiveName = v,
                        l -> l.hasLayout() ? l.activeBarName() : "")
                .documentation("Active bar by name (resolved to an index against the installed layout on load).").add()

                // Legacy positional keys (pre-name-keyed): decode into the positional fallback; encode ONLY
                // to round-trip an untouched component with no name form (else it migrates on the next save).
                .append(new KeyedCodec<>("Loadout", Codec.INT_ARRAY),
                        (l, v) -> l.legacySlots = v,
                        l -> l.hasLayout() ? null : l.legacySlots).add()
                .append(new KeyedCodec<>("ActiveLoadout", Codec.INTEGER),
                        (l, v) -> l.legacyActiveBar = v,
                        l -> l.hasLayout() ? null : l.legacyActiveBar).add()
                .append(new KeyedCodec<>("Highlights", Codec.INT_ARRAY),
                        (l, v) -> l.legacyHighlights = v,
                        l -> l.hasLayout() ? null : l.legacyHighlights).add()

                // Legacy v1 keys (single bar of ability-id strings + active cursor); decode-only,
                // resolved against the book on the first book-aware access.
                .append(new KeyedCodec<>("Slots", Codec.STRING_ARRAY), (l, v) -> l.legacyIds = v, l -> null).add()
                .append(new KeyedCodec<>("Active", Codec.INTEGER), (l, v) -> l.legacyActive = v != null ? v : -1, l -> null).add()
                .afterDecode(MIGRATIONS.andThen(AbilityLoadout::afterDecode))
                .build();
    }
}
