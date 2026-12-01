package me.antir.abilityframework.builtin.ability.components;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.components.PendingAttach;
import me.antir.abilityframework.builtin.ability.data.leveling.Leveling;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityPrograms;
import me.antir.abilityframework.builtin.ability.data.registry.ModRegistry;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.data.LearnedAbility;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.function.Consumer;

/**
 * Every ability an entity knows: the library, independent of the loadout
 * ({@link AbilityLoadoutComponent} owns "is this equipped").
 *
 * <ul>
 * <li>The row array is exactly sized (no capacity/count), so the codec can hand it over directly.</li>
 * <li>Rows are found by {@link AbilityKey}, compared with {@code ==}; a key resolves its own index, so
 *     no index column is kept. Derived columns parallel to the rows ({@link Leveling}, tap mask) are
 *     rebuilt together when {@link ProgramRegistry#generation()} or the rows move.</li>
 * <li>Derived columns come from the ability files; a component cannot know its entity, so
 *     mod-aware answers live in {@code AbilityApi} (e.g. {@code AbilityApi.leveling}).</li>
 * <li>A key no asset defines stays unbound but the row stays: ability ids are
 *     content-owned, and a temporarily missing pack must not delete progress.</li>
 * </ul>
 */
public final class AbilityStorageComponent implements Component<EntityStore>
{
    private static final Leveling[] NO_LEVELING = new Leveling[0];

    private LearnedAbility[] rows = LearnedAbility.EMPTY_ARRAY;

    /** Each row's compiled progression, so the tap path walks one array with no per-row lookup. */
    private transient Leveling[] leveling = NO_LEVELING;

    /** Union of every row's {@link Leveling#tapMask()}; second-tier tap reject behind {@code Progression.anyDeclares}. */
    private transient long tapMask;

    /** -1 so the columns read as stale before anything has compiled. */
    private transient int derivedGeneration = -1;

    public static ComponentType<EntityStore, AbilityStorageComponent> getComponentType() {
        return AbilityModule.get().getAbilityStorageComponentType();
    }


    // ======================== READING ========================
    public int getCount() {
        return this.rows.length;
    }

    public boolean isEmpty() {
        return this.rows.length == 0;
    }

    /** Live array. Rows may be mutated in place; structural changes go through learn/unlearn/revoke. */
    public LearnedAbility[] getRows() {
        return this.rows;
    }

    /** Positions are presentation order only. */
    @Nullable
    public LearnedAbility rowAt(int position) {
        return position >= 0 && position < this.rows.length ? this.rows[position] : null;
    }

    @Nullable
    public LearnedAbility getRow(@Nullable AbilityKey key)
    {
        int position = positionOf(key);
        return position >= 0 ? this.rows[position] : null;
    }

    /** For an id from outside. A name no key was ever made for cannot be a row, so it never scans. */
    @Nullable
    public LearnedAbility getRow(@Nullable String abilityId) {
        return getRow(AbilityKey.find(abilityId));
    }

    /** Dispatch-path form, for a caller holding {@code Program.abilityId()}. */
    @Nullable
    public LearnedAbility getRow(int abilityIndex) {
        return getRow(AbilityKey.byIndex(abilityIndex));
    }

    public int positionOf(@Nullable AbilityKey key)
    {
        if (key == null || key.isNone()) return -1;
        LearnedAbility[] rows = this.rows;
        for (int i = 0; i < rows.length; i++)
        {
            if (rows[i].key() == key) return i;
        }
        return -1;
    }

    public boolean knows(@Nullable AbilityKey key) {
        return positionOf(key) >= 0;
    }

    public boolean knows(@Nullable String abilityId) {
        return getRow(abilityId) != null;
    }

    public boolean knows(int abilityIndex) {
        return getRow(abilityIndex) != null;
    }

    /** Parallel to {@link #getRows()}; entries are {@link Leveling#NONE} rather than null. */
    public Leveling[] levelingColumn()
    {
        ensureDerived();
        return this.leveling;
    }

    public long tapMask()
    {
        ensureDerived();
        return this.tapMask;
    }

    /** Through the column when known, else the asset table, so a grant at an unlearned ability is a clean no-op. */
    public Leveling getLevelingForAbility(@Nullable AbilityKey key)
    {
        int position = positionOf(key);
        if (position >= 0)
        {
            Leveling[] column = levelingColumn();
            if (position < column.length) return column[position];
        }

        ProgramRegistry.Compiled compiled = ProgramRegistry.of(key);
        return compiled != null ? compiled.leveling() : Leveling.NONE;
    }

    public Leveling getLevelingForAbility(@Nullable String abilityId) {
        return getLevelingForAbility(AbilityKey.find(abilityId));
    }

    /** Rebuilds the derived columns when the program table or the rows moved. */
    private void ensureDerived()
    {
        int generation = ProgramRegistry.generation();
        if (this.derivedGeneration == generation && this.leveling.length == this.rows.length) return;

        int count = this.rows.length;
        Leveling[] progressions = count == 0 ? NO_LEVELING : new Leveling[count];
        long taps = 0L;

        for (int i = 0; i < count; i++)
        {
            ProgramRegistry.Compiled compiled = ProgramRegistry.of(this.rows[i].key());
            Leveling progression = compiled != null ? compiled.leveling() : Leveling.NONE;
            progressions[i] = progression;
            taps |= progression.tapMask();
        }

        this.leveling = progressions;
        this.tapMask = taps;
        this.derivedGeneration = generation;
    }

    /** Called by every write that changes which rows exist. */
    public void invalidateDerived() {
        this.derivedGeneration = -1;
    }

    // ======================== LEARNING ========================
    /**
     * Raw write: adds the ability or records another claim on it. Skips the {@code Unlock} gate
     * entirely; call {@code AbilityApi.learn} (or {@code AbilityApi.grant} to waive the gate).
     * Public only for {@code Unlocking} in another package. Never lowers an existing level and never
     * duplicates a claim.
     *
     * @param level  the level to seed a new row at, and the floor an existing row is raised to
     * @param source the claim to record, or null for the owner's own
     * @return the row, new or existing; never null
     */
    public LearnedAbility learn(AbilityKey key, int level, @Nullable String source)
    {
        LearnedAbility existing = getRow(key);
        if (existing != null)
        {
            if (level > existing.level()) existing.setLevel(level);
            existing.addSource(source);
            return existing;
        }

        LearnedAbility row = new LearnedAbility(key, level);
        row.addSource(source);

        int at = this.rows.length;
        this.rows = Arrays.copyOf(this.rows, at + 1);
        this.rows[at] = row;
        invalidateDerived();
        return row;
    }

    public LearnedAbility learn(String abilityId, int level, @Nullable String source) {
        return learn(AbilityKey.of(abilityId), level, source);
    }

    /**
     * Takes an already-built row (a claim that cleared its {@code Unlock} gate in
     * {@link AbilityUnlocksComponent}) with its level, xp, flags and sources intact. A key already
     * here (hand-edited save) merges under {@link #learn}'s rules.
     *
     * @return the adopted row, or the existing one it merged into
     */
    public LearnedAbility adopt(LearnedAbility row)
    {
        LearnedAbility existing = getRow(row.key());
        if (existing != null)
        {
            merge(existing, row);
            return existing;
        }

        int at = this.rows.length;
        this.rows = Arrays.copyOf(this.rows, at + 1);
        this.rows[at] = row;
        invalidateDerived();
        return row;
    }

    private static void merge(LearnedAbility into, LearnedAbility row)
    {
        if (row.level() > into.level()) into.setLevel(row.level());
        if (row.isPlayerOwned()) into.addSource(null);
        for (String source : row.getSources())
            into.addSource(source);
        into.setUnlockedMoves(into.unlockedMoves() | row.unlockedMoves());
    }

    /**
     * Forgets the ability outright, whatever claims it.
     *
     * @return whether it was known
     */
    public boolean unlearn(@Nullable AbilityKey key)
    {
        int position = positionOf(key);
        if (position < 0) return false;
        removeAt(position);
        return true;
    }

    public boolean unlearn(@Nullable String abilityId) {
        return unlearn(AbilityKey.find(abilityId));
    }

    /**
     * Drops one claim, and the row only if nothing else claims it (trait removal, respec, expiry).
     *
     * @return whether the row was dropped entirely
     */
    public boolean revoke(@Nullable AbilityKey key, @Nullable String source)
    {
        int position = positionOf(key);
        if (position < 0) return false;

        LearnedAbility row = this.rows[position];
        if (!row.removeSource(source)) return false;
        if (!row.isOrphaned()) return false;
        removeAt(position);
        return true;
    }

    public boolean revoke(@Nullable String abilityId, @Nullable String source) {
        return revoke(AbilityKey.find(abilityId), source);
    }

    /**
     * Drops a source's claim on every ability it granted.
     *
     * @return how many rows were dropped entirely
     */
    public int revokeAll(@Nullable String source)
    {
        // Both passes must use isOrphaned() alone, or the count and the copy disagree and leave nulls.
        int dropped = 0;
        for (LearnedAbility row : this.rows)
        {
            row.removeSource(source);
            if (row.isOrphaned()) dropped++;
        }
        if (dropped == 0) return 0;

        int surviving = this.rows.length - dropped;
        LearnedAbility[] next = surviving == 0 ? LearnedAbility.EMPTY_ARRAY : new LearnedAbility[surviving];
        int at = 0;
        for (LearnedAbility row : this.rows)
        {
            if (!row.isOrphaned()) next[at++] = row;
        }

        this.rows = next;
        invalidateDerived();
        return dropped;
    }

    /** Order-preserving: learned order is what a book UI shows. */
    private void removeAt(int position)
    {
        LearnedAbility[] next = this.rows.length == 1
            ? LearnedAbility.EMPTY_ARRAY : new LearnedAbility[this.rows.length - 1];
        System.arraycopy(this.rows, 0, next, 0, position);
        System.arraycopy(this.rows, position + 1, next, position, next.length - position);
        this.rows = next;
        invalidateDerived();
    }

    // ======================== CONVENIENCE ========================
    /** {@link LearnedAbility#DEFAULT_LEVEL} when not known. */
    public int getLevel(@Nullable AbilityKey key)
    {
        LearnedAbility row = getRow(key);
        return row != null ? row.level() : LearnedAbility.DEFAULT_LEVEL;
    }

    public int getLevel(@Nullable String abilityId) {
        return getLevel(AbilityKey.find(abilityId));
    }

    public int getLevel(int abilityIndex) {
        return getLevel(AbilityKey.byIndex(abilityIndex));
    }

    /** False when not known. */
    public boolean isEnabled(@Nullable AbilityKey key)
    {
        LearnedAbility row = getRow(key);
        return row != null && row.isEnabled();
    }

    public boolean isEnabled(@Nullable String abilityId) {
        return isEnabled(AbilityKey.find(abilityId));
    }

    // ======================== WALKING ========================
    public void forEach(Consumer<LearnedAbility> action)
    {
        for (LearnedAbility row : this.rows)
            action.accept(row);
    }

    @Override
    public Component<EntityStore> clone()
    {
        AbilityStorageComponent copy = new AbilityStorageComponent();
        copy.rows = this.rows.length == 0 ? LearnedAbility.EMPTY_ARRAY : new LearnedAbility[this.rows.length];
        for (int i = 0; i < this.rows.length; i++)
            copy.rows[i] = this.rows[i].copy();

        // Derived columns deliberately not copied; the copy rebuilds them.
        return copy;
    }

    // ======================== PERSISTENCE ========================
    private LearnedAbility[] getSavedRows() {
        return this.rows.length == 0 ? null : this.rows;
    }

    /** Merges rows whose ids differ only in case (older saves compared by string): they are one key now. */
    private void setSavedRows(@Nullable LearnedAbility[] value)
    {
        this.rows = LearnedAbility.EMPTY_ARRAY;
        if (value != null)
        {
            for (LearnedAbility row : value)
            {
                if (row != null && !row.key().isNone()) adopt(row);
            }
        }
        invalidateDerived();
    }

    public static final BuilderCodec<AbilityStorageComponent> CODEC = BuilderCodec
        .builder(AbilityStorageComponent.class, AbilityStorageComponent::new)
        .append(new KeyedCodec<>("Abilities", new ArrayCodec<>(LearnedAbility.CODEC, LearnedAbility[]::new)), AbilityStorageComponent::setSavedRows, AbilityStorageComponent::getSavedRows)
        .documentation("Every ability the entity knows, one document per row, in learned order.").add()
        .build();
}
