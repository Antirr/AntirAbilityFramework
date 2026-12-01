package me.antir.abilityframework.builtin.ability.components;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.data.SourcedRow;
import me.antir.abilityframework.components.PendingAttach;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityMod;
import me.antir.abilityframework.builtin.ability.data.mod.ModStack;
import me.antir.abilityframework.builtin.ability.data.registry.ModRegistry;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.builtin.ability.data.registry.VariantRegistry;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * The structural mods an entity carries (added moves, grafted instructions, retuned blocks), as
 * opposed to {@link ValueOverridesComponent}'s per-read number changes. Mods are folded in by
 * compiling; this holds only which compiled variant the entity is on. Variants live in
 * {@code VariantRegistry}, keyed by mod combination and shared across entities.
 *
 * <ul>
 * <li>Rows are keyed by source: re-granting a source replaces. Different sources granting one mod
 *     add their stacks, capped by the mod's {@code Stacking.Max} (default 1).</li>
 * <li>Only rows granted with {@code persist} are saved; timed ones are aged by offline time.
 *     Derived grants (talent, race, socket) are regranted by their granter's join hook.</li>
 * <li>Both caches (live set, per-ability variant) are checked lazily on read against
 *     {@link #version}, the nearest deadline and the asset generation.</li>
 * </ul>
 */
public final class AbilityModsComponent implements Component<EntityStore>
{
    public static final BuilderCodec<AbilityModsComponent> CODEC;

    private static final Row[] NO_ROWS = new Row[0];
    private static final String[] NO_NAMES = new String[0];
    private static final float[] NO_FLOATS = new float[0];
    private static final int[] NO_MODS = new int[0];

    /** Resolutions remembered at once; a miss costs one hash probe into VariantRegistry. */
    private static final int CACHE_SLOTS = 8;

    /** Copy-on-write. */
    private Row[] rows = NO_ROWS;

    /** Bumped on every grant and revoke; caches here and outside compare against it. */
    public int version = 1;

    /** Set by decode; cleared by the first read that has a tick to rebuild deadlines with. */
    private boolean pending;

    // The live set, sorted by index for binary search.
    private transient int[] active = NO_MODS;
    /** Stacks per {@link #active} entry, summed across sources and capped. Parallel so the sort stays intact. */
    private transient int[] activeStacks = NO_MODS;
    private transient int activeVersion = -1;
    /** The nearest deadline among the live rows; the set is rebuilt once the tick reaches it. */
    private transient long activeUntil = Long.MAX_VALUE;

    // The resolution cache: ability index to the variant it resolved to, under one (version, epoch).
    private transient int[] cachedAbility = NO_MODS;
    private transient ProgramRegistry.Compiled[] cachedVariant;
    private transient int cachedCount;
    private transient int cachedAt;
    private transient int cachedVersion = -1;
    private transient int cachedGeneration = -1;

    // Encode staging, sampled once by the Sources column so every column describes the same rows.
    private transient Row[] savedRows = NO_ROWS;
    private transient long savedAtMs;

    // Decode landing zone; drained by resolveDecoded().
    private String[] decodedSources = NO_NAMES;
    private String[] decodedMods = NO_NAMES;
    private int[] decodedStacks = NO_MODS;
    private float[] decodedLeft = NO_FLOATS;
    private long decodedSavedAtMs;

    public static ComponentType<EntityStore, AbilityModsComponent> getComponentType() {
        return AbilityModule.get().getAbilityModsComponentType();
    }

    /** Used by {@code ModGrant}. */
    public static Row row(String source, String modId, int modIndex, int stacks, long until, long untilMs, boolean persist)
    {
        return new Row(source, modId, modIndex, stacks, until, untilMs, 0.0f, persist);
    }

    // ======================== RESOLVING ========================
    /** The compiled form of an ability as this entity's mods leave it. Hot path; cached per ability. */
    public ProgramRegistry.Compiled resolve(@Nullable ProgramRegistry.Compiled base, long tick, int tps)
    {
        if (base == null) return null;

        int epoch = ProgramRegistry.generation();
        if (this.cachedVersion != this.version || this.cachedGeneration != epoch
            || tick >= this.activeUntil)
        {
            invalidate(epoch);
        }

        int abilityIndex = base.abilityIndex();
        for (int i = 0; i < this.cachedCount; i++)
        {
            if (this.cachedAbility[i] == abilityIndex) return this.cachedVariant[i];
        }

        ProgramRegistry.Compiled resolved = VariantRegistry.variantOf(base, applied(abilityIndex, tick, tps));
        remember(abilityIndex, resolved);
        return resolved;
    }

    /**
     * The entity's mods reaching an ability, {@link ModStack}-packed, in the ability's merge order
     * (priority, id). That order must be kept so equal mod sets map to one shared variant.
     */
    public int[] applied(int abilityIndex, long tick, int tps)
    {
        int[] reaching = ModRegistry.reaching(abilityIndex);
        if (reaching.length == 0) return NO_MODS;

        int[] live = activeMods(tick, tps);
        if (live.length == 0) return NO_MODS;

        int[] stacks = this.activeStacks;
        int[] out = null;
        int at = 0;
        for (int mod : reaching)
        {
            int slot = Arrays.binarySearch(live, mod);
            if (slot < 0) continue;
            if (out == null) out = new int[Math.min(reaching.length, live.length)];
            out[at++] = ModStack.pack(mod, stacks[slot]);
        }
        if (out == null) return NO_MODS;
        return at == out.length ? out : Arrays.copyOf(out, at);
    }

    /** Stacks held across all sources, after the mod's ceiling; 0 when none. */
    public int stacksOf(int modIndex, long tick, int tps)
    {
        int[] live = activeMods(tick, tps);
        int slot = Arrays.binarySearch(live, modIndex);
        return slot < 0 ? 0 : this.activeStacks[slot];
    }

    public int stacksOf(@Nullable String modId, long tick, int tps)
    {
        AbilityMod mod = ModRegistry.of(modId);
        return mod != null ? stacksOf(mod.index(), tick, tps) : 0;
    }

    /**
     * The mods currently held, sorted by index. Rebuilt when the version moves or the nearest deadline
     * passes; expiry is lazy, checked here rather than swept.
     */
    public int[] activeMods(long tick, int tps)
    {
        if (this.pending) restore(tick, tps);
        if (this.activeVersion == this.version && tick < this.activeUntil) return this.active;

        Row[] current = this.rows;
        int[] built = current.length == 0 ? NO_MODS : new int[current.length];
        int[] counts = current.length == 0 ? NO_MODS : new int[current.length];
        long nearest = Long.MAX_VALUE;
        int at = 0;
        for (Row row : current)
        {
            if (row.lapsed(tick)) continue;
            if (row.until() > 0L && row.until() < nearest) nearest = row.until();

            // Sorted insert; two sources granting one mod add their stacks.
            int index = row.modIndex;
            int slot = 0;
            while (slot < at && built[slot] < index) slot++;
            if (slot < at && built[slot] == index)
            {
                counts[slot] += row.stacks;
                continue;
            }
            System.arraycopy(built, slot, built, slot + 1, at - slot);
            System.arraycopy(counts, slot, counts, slot + 1, at - slot);
            built[slot] = index;
            counts[slot] = row.stacks;
            at++;
        }

        // Ceiling applied after the sum, here rather than at grant: the mod may not have been loaded then.
        for (int i = 0; i < at; i++)
        {
            AbilityMod mod = ModRegistry.at(built[i]);
            counts[i] = mod != null ? Math.max(1, mod.clampStacks(counts[i])) : Math.min(counts[i], ModStack.MAX_STACKS);
        }

        this.active = at == 0 ? NO_MODS : (at == built.length ? built : Arrays.copyOf(built, at));
        this.activeStacks = at == 0 ? NO_MODS : (at == counts.length ? counts : Arrays.copyOf(counts, at));
        this.activeVersion = this.version;
        this.activeUntil = nearest;
        return this.active;
    }

    private void invalidate(int epoch)
    {
        this.cachedCount = 0;
        this.cachedAt = 0;
        this.cachedVersion = this.version;
        this.cachedGeneration = epoch;
        this.activeVersion = -1;
    }

    private void remember(int abilityIndex, ProgramRegistry.Compiled resolved)
    {
        if (this.cachedVariant == null)
        {
            this.cachedAbility = new int[CACHE_SLOTS];
            this.cachedVariant = new ProgramRegistry.Compiled[CACHE_SLOTS];
        }

        // Round-robin once full.
        int slot = this.cachedCount < CACHE_SLOTS ? this.cachedCount++ : this.cachedAt;
        this.cachedAt = (slot + 1) % CACHE_SLOTS;
        this.cachedAbility[slot] = abilityIndex;
        this.cachedVariant[slot] = resolved;
    }

    // ======================== GRANTING ========================
    public void set(Row row)
    {
        if (row == null) return;
        this.rows = SourcedRow.put(this.rows, row);
        this.version++;
    }

    public boolean clear(@Nullable String source)
    {
        int at = SourcedRow.indexOf(this.rows, source);
        if (at < 0) return false;
        this.rows = SourcedRow.without(this.rows, at, NO_ROWS);
        this.version++;
        return true;
    }

    public void clear()
    {
        this.rows = NO_ROWS;
        this.version++;
    }

    /** Housekeeping only: {@link #activeMods} skips lapsed rows anyway. */
    public boolean sweep(long tick)
    {
        Row[] kept = SourcedRow.live(this.rows, tick, NO_ROWS);
        if (kept == this.rows) return false;
        this.rows = kept;
        this.version++;
        return true;
    }

    public boolean has(String source) {
        return SourcedRow.indexOf(this.rows, source) >= 0;
    }

    /** Stacks one source holds, unclamped; what a granter adding "one more" reads. */
    public int stacksFrom(@Nullable String source)
    {
        for (Row row : this.rows)
        {
            if (row.source.equals(source)) return row.stacks;
        }
        return 0;
    }

    /** Whether any source holds the mod. */
    public boolean holds(@Nullable String modId)
    {
        if (modId == null) return false;
        for (Row row : this.rows)
        {
            if (row.modId.equals(modId)) return true;
        }
        return false;
    }

    /** Live array; never write through it. */
    public Row[] rows() {
        return this.rows;
    }

    public boolean isEmpty() {
        return this.rows.length == 0;
    }

    public int size() {
        return this.rows.length;
    }

    /** Turns restored seconds into tick deadlines; decode has no world tick to do it with. */
    public void restore(long tick, int tps)
    {
        this.pending = false;
        Row[] resolved = SourcedRow.restored(this.rows, tick, tps);
        if (resolved == null) return;
        this.rows = resolved;
        this.version++;
    }

    // ======================== PERSISTENCE ========================
    /** Called by the {@code Sources} column (encoded first); the other columns read what it staged. */
    private void snapshot()
    {
        this.savedAtMs = System.currentTimeMillis();
        this.savedRows = SourcedRow.savable(this.rows, this.savedAtMs, NO_ROWS);
    }

    private Row[] staged()
    {
        if (this.savedRows == NO_ROWS && this.savedAtMs == 0L) snapshot();
        return this.savedRows;
    }

    public String[] savedSources()
    {
        snapshot();
        String[] out = new String[this.savedRows.length];
        for (int i = 0; i < out.length; i++) out[i] = this.savedRows[i].source;
        return out;
    }

    public String[] savedMods()
    {
        Row[] rows = staged();
        String[] out = new String[rows.length];
        for (int i = 0; i < out.length; i++) out[i] = rows[i].modId;
        return out;
    }

    public int[] savedStacks()
    {
        Row[] rows = staged();
        int[] out = new int[rows.length];
        for (int i = 0; i < out.length; i++) out[i] = rows[i].stacks;
        return out;
    }

    public float[] savedLeft()
    {
        Row[] rows = staged();
        float[] out = new float[rows.length];
        for (int i = 0; i < out.length; i++) out[i] = rows[i].secondsLeft(this.savedAtMs);
        return out;
    }

    public long savedAt()
    {
        staged();
        return this.savedAtMs;
    }

    public void setSavedSources(String[] value) {
        this.decodedSources = value != null ? value : NO_NAMES;
    }

    public void setSavedMods(String[] value) {
        this.decodedMods = value != null ? value : NO_NAMES;
    }

    /** Absent in older saves; rows then restore at one stack. */
    public void setSavedStacks(int[] value) {
        this.decodedStacks = value != null ? value : NO_MODS;
    }

    public void setSavedLeft(float[] value) {
        this.decodedLeft = value != null ? value : NO_FLOATS;
    }

    public void setSavedAt(long value) {
        this.decodedSavedAtMs = value;
    }

    /**
     * Rebuilds the rows, re-interning mod ids and ageing timed rows by offline time. Unloaded mod ids
     * are kept (content-owned, so a temporarily disabled pack must not strip grants); they reach
     * nothing until loaded.
     */
    public void resolveDecoded()
    {
        int length = this.decodedSources.length;
        if (length == 0) return;

        float offline = SourcedRow.offlineSeconds(this.decodedSavedAtMs);

        Row[] restored = new Row[length];
        int at = 0;
        for (int i = 0; i < length; i++)
        {
            String source = this.decodedSources[i];
            String modId = i < this.decodedMods.length ? this.decodedMods[i] : null;
            if (source == null || source.isEmpty() || modId == null || modId.isEmpty()) continue;

            float saved = i < this.decodedLeft.length ? this.decodedLeft[i] : 0.0f;
            float left = saved - offline;
            if (saved > 0.0f && left <= 0.0f) continue;

            int stacks = i < this.decodedStacks.length ? this.decodedStacks[i] : 1;
            restored[at++] = new Row(source, modId, ModRegistry.IDS.intern(modId), stacks, 0L, 0L,
                saved > 0.0f ? left : 0.0f, true);
        }

        if (at > 0)
        {
            this.rows = Arrays.copyOf(restored, at);
            this.pending = true;
            this.version++;
        }

        this.decodedSources = NO_NAMES;
        this.decodedMods = NO_NAMES;
        this.decodedStacks = NO_MODS;
        this.decodedLeft = NO_FLOATS;
    }

    @Override
    public String toString()
    {
        StringBuilder out = new StringBuilder("AbilityModsComponent[v").append(this.version).append(']');
        for (Row row : this.rows)
            out.append("\n  ").append(row);
        return out.toString();
    }

    @Override
    public Component<EntityStore> clone()
    {
        AbilityModsComponent copy = new AbilityModsComponent();
        // Rows shared (immutable, copy-on-write); derived caches deliberately not copied.
        copy.rows = this.rows;
        copy.version = this.version;
        copy.pending = this.pending;
        return copy;
    }

    static
    {
        CODEC = BuilderCodec.builder(AbilityModsComponent.class, AbilityModsComponent::new)
                        // Sources must be first: encoding it samples the clock and stages the rows.
                        .append(new KeyedCodec<>("Sources", Codec.STRING_ARRAY), AbilityModsComponent::setSavedSources, AbilityModsComponent::savedSources)
                        .documentation("Who granted each mod — the key that replaces or revokes it.").add()
                        .append(new KeyedCodec<>("Mods", Codec.STRING_ARRAY), AbilityModsComponent::setSavedMods, AbilityModsComponent::savedMods)
                        .documentation("The mod each source granted, by id.").add()
                        .append(new KeyedCodec<>("Stacks", Codec.INT_ARRAY), AbilityModsComponent::setSavedStacks, AbilityModsComponent::savedStacks)
                        .documentation("How many stacks each source is holding; absent in an older save, which restores at one.").add()
                        .append(new KeyedCodec<>("Left", Codec.FLOAT_ARRAY), AbilityModsComponent::setSavedLeft, AbilityModsComponent::savedLeft)
                        .documentation("Seconds left at the moment of the save; 0 for one held until something revokes it.").add()
                        .append(new KeyedCodec<>("SavedAt", Codec.LONG), AbilityModsComponent::setSavedAt, AbilityModsComponent::savedAt)
                        .documentation("Wall clock at the save, so time spent offline counts against every timed mod.").add()
                        .afterDecode(AbilityModsComponent::resolveDecoded)
                        .build();
    }

    /**
     * One source's grant. Immutable, so {@link #clone()} can share the array. Keeps the mod's
     * spelling for disk because the interned index is session-scoped.
     */
    public static final class Row extends SourcedRow<Row>
    {
        private final String modId;
        private final int modIndex;

        /** Stacks held by this source (at least one), so each source can be revoked independently. */
        private final int stacks;

        /** {@code source} is who granted it: {@code "talent:Burning_Fists"}, {@code "socket:2"}, {@code "Domain"}. */
        Row(String source, String modId, int modIndex, int stacks, long until, long untilMs, float pendingSeconds, boolean persist)
        {
            super(source, until, untilMs, pendingSeconds, persist);
            this.modId = modId;
            this.modIndex = modIndex;
            this.stacks = Math.max(1, stacks);
        }

        public String modId() {
            return this.modId;
        }

        /** Session-scoped; never persist it. */
        public int modIndex() {
            return this.modIndex;
        }

        /** Before the mod's own ceiling is applied. */
        public int stacks() {
            return this.stacks;
        }

        @Override
        public Row withDeadline(long until, long untilMs) {
            return new Row(this.source, this.modId, this.modIndex, this.stacks, until, untilMs, 0.0f, this.persist);
        }

        @Override
        public String toString()
        {
            StringBuilder out = new StringBuilder(this.source).append(": ").append(this.modId);
            if (this.stacks > 1) out.append(" x").append(this.stacks);
            if (this.until() > 0L) out.append(", until ").append(this.until());
            return out.toString();
        }
    }
}
