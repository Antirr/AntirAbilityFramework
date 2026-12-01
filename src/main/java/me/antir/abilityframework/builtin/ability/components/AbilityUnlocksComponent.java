package me.antir.abilityframework.builtin.ability.components;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.data.LearnedAbility;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.function.Consumer;

/**
 * Abilities claimed for this entity whose {@code Unlock} gate it does not meet yet. Kept out of
 * {@link AbilityStorageComponent} so {@code knows()} always means "known and usable".
 *
 * <ul>
 * <li>Claims are the same {@link LearnedAbility} objects; unlocking splices the row into the library
 *     unchanged ({@link #take}).</li>
 * <li>Requirements live on the compiled {@code UnlockGate}, not here. Locked moves of a known
 *     ability are the missing bits of {@link LearnedAbility#unlockedMoves()}.</li>
 * <li>Claims persist, with the same row codec as the library.</li>
 * </ul>
 */
public final class AbilityUnlocksComponent implements Component<EntityStore>
{
    public static final BuilderCodec<AbilityUnlocksComponent> CODEC = BuilderCodec.builder(AbilityUnlocksComponent.class, AbilityUnlocksComponent::new)
            .append(new KeyedCodec<>("Locked", new ArrayCodec<>(LearnedAbility.CODEC, LearnedAbility[]::new)), AbilityUnlocksComponent::setSavedRows, AbilityUnlocksComponent::getSavedRows)
            .documentation("Abilities claimed for this entity whose Unlock gate is not met yet, in claimed order.").add()
            .build();

    private LearnedAbility[] rows = LearnedAbility.EMPTY_ARRAY;

    public static ComponentType<EntityStore, AbilityUnlocksComponent> getComponentType() {
        return AbilityModule.get().getAbilityUnlocksComponentType();
    }

    // ======================== READING ========================
    public int count() {
        return this.rows.length;
    }

    public boolean isEmpty() {
        return this.rows.length == 0;
    }

    /** Live array. Each row's gate is {@code ProgramRegistry.of(row.key()).gates().ability()}. */
    public LearnedAbility[] rows() {
        return this.rows;
    }

    @Nullable
    public LearnedAbility row(@Nullable AbilityKey key)
    {
        int position = positionOf(key);
        return position >= 0 ? this.rows[position] : null;
    }

    @Nullable
    public LearnedAbility row(@Nullable String abilityId) {
        return row(AbilityKey.find(abilityId));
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

    public boolean isWaiting(@Nullable AbilityKey key) {
        return positionOf(key) >= 0;
    }

    public boolean isWaiting(@Nullable String abilityId) {
        return row(abilityId) != null;
    }

    // ======================== WALKING ========================
    public void forEach(Consumer<LearnedAbility> action)
    {
        for (LearnedAbility row : this.rows)
            action.accept(row);
    }

    // ======================== CLAIMING ========================
    /**
     * Same rules as {@link AbilityStorageComponent#learn}: never lowers a level, never duplicates a source.
     *
     * @param source the claim to record, or null for the owner's own
     */
    public LearnedAbility claim(AbilityKey key, int level, @Nullable String source)
    {
        LearnedAbility existing = row(key);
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
        return row;
    }

    public LearnedAbility claim(String abilityId, int level, @Nullable String source) {
        return claim(AbilityKey.of(abilityId), level, source);
    }

    /**
     * Removes a claim and returns it for the caller to splice into the library.
     *
     * @return the row, or null when nothing was waiting on that ability
     */
    @Nullable
    public LearnedAbility take(@Nullable AbilityKey key)
    {
        int position = positionOf(key);
        if (position < 0) return null;

        LearnedAbility row = this.rows[position];
        removeAt(position);
        return row;
    }

    @Nullable
    public LearnedAbility take(@Nullable String abilityId) {
        return take(AbilityKey.find(abilityId));
    }

    /** Drops a claim outright, whatever holds it. */
    public boolean drop(@Nullable AbilityKey key) {
        return take(key) != null;
    }

    public boolean drop(@Nullable String abilityId) {
        return take(abilityId) != null;
    }

    /**
     * Drops one claim, and the row only if nothing else claims it.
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
     * Same shape as {@link AbilityStorageComponent#revokeAll}: both passes use {@code isOrphaned} alone.
     *
     * @return how many rows went entirely
     */
    public int revokeAll(@Nullable String source)
    {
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
        return dropped;
    }

    /** Order-preserving, so a UI list does not shuffle. */
    private void removeAt(int position)
    {
        LearnedAbility[] next = this.rows.length == 1 ? LearnedAbility.EMPTY_ARRAY : new LearnedAbility[this.rows.length - 1];
        System.arraycopy(this.rows, 0, next, 0, position);
        System.arraycopy(this.rows, position + 1, next, position, next.length - position);
        this.rows = next;
    }

    @Override
    public Component<EntityStore> clone()
    {
        AbilityUnlocksComponent copy = new AbilityUnlocksComponent();
        copy.rows = this.rows.length == 0 ? LearnedAbility.EMPTY_ARRAY : new LearnedAbility[this.rows.length];
        for (int i = 0; i < this.rows.length; i++)
            copy.rows[i] = this.rows[i].copy();
        return copy;
    }

    // ======================== PERSISTENCE ========================
    private LearnedAbility[] getSavedRows() {
        return this.rows.length == 0 ? null : this.rows;
    }

    private void setSavedRows(@Nullable LearnedAbility[] value)
    {
        this.rows = value != null ? value : LearnedAbility.EMPTY_ARRAY;
    }
}
