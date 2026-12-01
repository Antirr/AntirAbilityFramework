package me.antir.abilityframework.builtin.ability.data.summon;

import me.antir.abilityframework.builtin.ability.api.AbilityApi;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.AbilityRecordsComponent;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Summoned;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.keys.DataType;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.components.PendingAttach;

import javax.annotation.Nullable;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Static accessors over an owner's {@link TameRecord} rows, stored in {@code AbilityRecordsComponent}
 * under {@link #TAME}. Reads are absence-tolerant and never attach a component.
 */
public final class SummonTames
{
    /** {@link DataKey.Lifetime#PERSISTENT}: saved and not cleared on death (dying is how taming fights end). */
    public static final DataType<TameRecord> TAME = AbilityVocabulary.registerKeyedDataType(
        "SummonTame", TameRecord.class, DataKey.Lifetime.PERSISTENT, r -> r.abilityId, TameRecord::new);

    private SummonTames() {}

    /**
     * Forces {@link #TAME} to register at module setup. A type registered after entities begin
     * decoding cannot claim their already-unresolved rows ({@code AbilityVocabulary.markRecordsDecoded}).
     */
    public static void register() {
        // Class initialisation is the registration.
    }

    // ======================== READING ========================
    /** Null when the owner has never met this summonable. */
    @Nullable
    public static TameRecord find(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> owner,
                                  @Nullable String abilityId)
    {
        if (abilityId == null || abilityId.isEmpty()) return null;
        return AbilityApi.recordRow(access, owner, TAME, abilityId);
    }

    public static boolean isTamed(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> owner,
                                  @Nullable String abilityId)
    {
        TameRecord row = find(access, owner, abilityId);
        return row != null && row.isTamed();
    }

    /** Extra live summons of a kind this owner has earned beyond the ability's own cap. */
    public static int capacityBonus(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> owner,
                                    @Nullable String abilityId)
    {
        TameRecord row = find(access, owner, abilityId);
        return row != null ? row.capacityBonus : 0;
    }

    public static List<TameRecord> rows(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> owner)
    {
        if (owner == null || !owner.isValid()) return List.of();
        AbilityRecordsComponent records = access.getComponent(owner, AbilityRecordsComponent.getComponentType());
        return records == null ? List.of() : records.rows(TAME);
    }

    /** Allocation-free walk for the damage path ({@link #rows} allocates a view). */
    public static void forEachRow(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> owner,
                                  Consumer<TameRecord> consumer)
    {
        if (owner == null || !owner.isValid()) return;
        AbilityRecordsComponent records = access.getComponent(owner, AbilityRecordsComponent.getComponentType());
        if (records != null) records.forEachRow(TAME, consumer);
    }

    // ======================== LIVE BODIES ========================
    /** Every summon the owner has out, across kinds; an empty group means all groups. */
    public static void forEachLive(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> owner,
                                   @Nullable String group, Consumer<Ref<EntityStore>> consumer)
    {
        forEachRow(access, owner, row -> row.forEachLive(access, group, consumer));
    }

    /** Counts a group's living members, pruning entries that no longer resolve. */
    public static int pruneAndCount(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> owner,
                                    @Nullable String group)
    {
        int alive = 0;
        for (TameRecord row : rows(access, owner))
        {
            alive += row.pruneAndCount(access, group);
        }
        return alive;
    }

    public static boolean hasAnyLive(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> owner)
    {
        for (TameRecord row : rows(access, owner))
        {
            if (row.hasLive()) return true;
        }
        return false;
    }

    /** The longest-standing member of a group across every kind, or null. */
    @Nullable
    public static Ref<EntityStore> oldestInGroup(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> owner,
                                                 @Nullable String group)
    {
        Ref<EntityStore> oldest = null;
        long oldestTick = Long.MAX_VALUE;

        for (TameRecord row : rows(access, owner))
        {
            Ref<EntityStore> candidate = row.oldestInGroup(access, group);
            if (candidate == null) continue;

            Summoned tag = access.getComponent(candidate, Summoned.getComponentType());
            long tick = tag != null ? tag.summonedAtTick : Long.MAX_VALUE;
            if (oldest != null && tick >= oldestTick) continue;

            oldest = candidate;
            oldestTick = tick;
        }
        return oldest;
    }

    /** Drops a body from whichever row names it; tries the given ability's row first. */
    public static boolean removeLive(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> owner,
                                     @Nullable String abilityId, @Nullable UUID uuid)
    {
        if (uuid == null) return false;

        TameRecord named = find(access, owner, abilityId);
        if (named != null && named.removeLive(uuid)) return true;

        for (TameRecord row : rows(access, owner))
        {
            if (row.removeLive(uuid)) return true;
        }
        return false;
    }

    // ======================== WRITING ========================
    /**
     * Adds an untamed row if missing. Goes through {@code PendingAttach} so two writers in one tick
     * share one component.
     */
    public static TameRecord ensureRow(ComponentAccessor<EntityStore> access, Ref<EntityStore> owner,
                                       String abilityId, long tick)
    {
        return PendingAttach.attach(access, owner, AbilityRecordsComponent.getComponentType(),
            AbilityRecordsComponent::new, tick).ensureRow(TAME, abilityId);
    }

    /**
     * Completes the taming step. Must not touch the standing orders, or a player's disabled order
     * would be re-enabled on re-taming ({@link TameRecord#defendOwner}).
     *
     * @return whether this changed anything
     */
    public static boolean markTamed(ComponentAccessor<EntityStore> access, Ref<EntityStore> owner,
                                    @Nullable String abilityId, @Nullable String type, long tick)
    {
        if (abilityId == null || abilityId.isEmpty()) return false;

        TameRecord row = ensureRow(access, owner, abilityId, tick);
        if (row.tamed && !row.lost) return false;

        row.tamed = true;
        row.lost = false;
        row.type = type == null ? "" : type;
        return true;
    }

    /** Ends a relationship for good. Never creates a row, so it cannot pre-refuse a later grant. */
    public static boolean markLost(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> owner,
                                   @Nullable String abilityId)
    {
        TameRecord row = find(access, owner, abilityId);
        if (row == null || row.lost) return false;

        row.lost = true;
        return true;
    }

    /** Drops a relationship entirely (unlearned or stolen). Never attaches a component. */
    public static boolean forget(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> owner,
                                 @Nullable String abilityId)
    {
        if (abilityId == null || abilityId.isEmpty()) return false;
        if (owner == null || !owner.isValid()) return false;

        AbilityRecordsComponent records = access.getComponent(owner, AbilityRecordsComponent.getComponentType());
        return records != null && records.removeRow(TAME, abilityId);
    }
}
