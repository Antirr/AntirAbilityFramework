package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.SystemGroup;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.RefSystem;
import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageModule;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathSystems;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.modules.entitystats.asset.DefaultEntityStatTypes;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.AbilityCooldownsComponent;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Summoned;
import me.antir.abilityframework.builtin.ability.components.markers.Summoner;
import me.antir.abilityframework.builtin.ability.data.cooldown.CooldownKeys;
import me.antir.abilityframework.builtin.ability.data.summon.SummonOrders;
import me.antir.abilityframework.builtin.ability.data.summon.SummonTames;
import me.antir.abilityframework.builtin.ability.data.summon.TameRecord;
import me.antir.abilityframework.components.PendingAttach;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/** The systems that turn a hostile summon into somebody's, and keep a tamed one theirs. */
public final class SummonTamingSystems
{
    private SummonTamingSystems() {}

    /**
     * Winning one by killing it: the owner lands the fatal blow on their own untamed summon, so the
     * relationship is recorded and the next summoning arrives loyal. Predicted from the blow on the
     * damage event, where the attacker is certain, rather than read back from the death record.
     */
    public static final class KillTame extends DamageEventSystem
    {
        @Override
        public Query<EntityStore> getQuery() {
            // Only summons carry this, so other hits never reach the system.
            return Archetype.of(Summoned.getComponentType());
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
        {
            if (damage.isCancelled() || damage.getAmount() <= 0.0f) return;

            Summoned tag = chunk.getComponent(entityIdx, Summoned.getComponentType());
            if (tag == null || tag.tamed || !tag.tamesOnDeath() || tag.abilityId.isEmpty()) return;

            Ref<EntityStore> victim = chunk.getReferenceTo(entityIdx);
            Ref<EntityStore> attacker = DynamicMarkerSystems.attackerOf(damage);
            if (attacker == null) return;

            if (!tag.isOwnedBy(SummonSystems.uuidOf(store, attacker))) return;
            if (!isPredictedFatal(store, victim, damage)) return;

            long tick = store.getExternalData().getWorld().getTick();
            String type = tag.capturesAlive() ? TameRecord.TYPE_SUBDUE : TameRecord.TYPE_CONQUER;
            if (SummonTames.markTamed(commandBuffer, attacker, tag.abilityId, type, tick)) tag.tamed = true;
        }

        private static boolean isPredictedFatal(Store<EntityStore> store, Ref<EntityStore> victim, Damage damage)
        {
            EntityStatMap stats = store.getComponent(victim, EntityStatMap.getComponentType());
            if (stats == null) return false;
            EntityStatValue health = stats.get(DefaultEntityStatTypes.getHealth());
            return health != null && health.get() - damage.getAmount() <= 0.0f;
        }
    }

    /**
     * A tamed summon cannot be hurt by its owner, nor by the owner's other tamed summons.
     *
     * <p>Attitude alone cannot fix friendly fire: {@code Template_Predator} answers any damage with a
     * 60-second hostile override at blackboard priority 0, ahead of {@link SummonSystems.AttitudeLens}
     * (150), so the pack would fight itself. Cancelling in the filter group means the blow never lands
     * and the damage sensor that writes the override never sees it. Untamed ones stay vulnerable to
     * their owner: beating them is how they are won.
     */
    public static final class OwnerGuard extends DamageEventSystem
    {
        @Nullable
        @Override
        public SystemGroup<EntityStore> getGroup() {
            return DamageModule.get().getFilterDamageGroup();
        }

        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(Summoned.getComponentType());
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
        {
            if (damage.isCancelled()) return;

            Summoned tag = chunk.getComponent(entityIdx, Summoned.getComponentType());
            if (tag == null || !tag.tamed || tag.ownerUuid == null) return;

            Ref<EntityStore> attacker = DynamicMarkerSystems.attackerOf(damage);
            if (attacker == null) return;

            // The owner themselves.
            if (tag.isOwnedBy(SummonSystems.uuidOf(store, attacker)))
            {
                damage.setCancelled(true);
                return;
            }

            // A packmate: both tamed, one owner.
            Summoned attackerTag = store.getComponent(attacker, Summoned.getComponentType());
            if (attackerTag != null && attackerTag.tamed && tag.ownerUuid.equals(attackerTag.ownerUuid))
                damage.setCancelled(true);
        }
    }

    /**
     * The other direction: a tamed summon cannot hurt its owner. Its own system because the victim is
     * the owner (queried on {@link Summoner}). Otherwise a pet's stray area hit would trigger
     * {@link DefendOwner} and {@link SummonSystems.Assist} against it and start the override loop
     * described on {@link OwnerGuard}. Untamed summons can still hurt their summoner (the taming fight).
     */
    public static final class PackGuard extends DamageEventSystem
    {
        @Nullable
        @Override
        public SystemGroup<EntityStore> getGroup() {
            return DamageModule.get().getFilterDamageGroup();
        }

        @Override
        public Query<EntityStore> getQuery() {
            // Only owners with something out.
            return Archetype.of(Summoner.getComponentType());
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
        {
            if (damage.isCancelled()) return;

            Ref<EntityStore> attacker = DynamicMarkerSystems.attackerOf(damage);
            if (attacker == null) return;

            Summoned attackerTag = store.getComponent(attacker, Summoned.getComponentType());
            if (attackerTag == null || !attackerTag.tamed) return;

            Ref<EntityStore> owner = chunk.getReferenceTo(entityIdx);
            if (attackerTag.isOwnedBy(SummonSystems.uuidOf(store, owner))) damage.setCancelled(true);
        }
    }

    /**
     * When somebody with a taming book is hit, every live summon of a kind whose record says it defends
     * them turns on the attacker. The persistent, per-kind sibling of {@link SummonSystems.Assist}: it
     * survives dismissals and relogs.
     */
    public static final class DefendOwner extends DamageEventSystem
    {
        /**
         * The {@link Summoner} mark, since records are invisible to queries. The mark lands when the cast's
         * buffer is consumed, so a hit inside that one-tick window does not rally the pack.
         */
        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(Summoner.getComponentType());
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
        {
            if (damage.isCancelled() || damage.getAmount() <= 0.0f) return;

            Ref<EntityStore> owner = chunk.getReferenceTo(entityIdx);
            Ref<EntityStore> attacker = DynamicMarkerSystems.attackerOf(damage);
            if (attacker == null || attacker.getIndex() == owner.getIndex()) return;

            // Their own tamed summon's splash is not an attack. An untamed one falls through: its fight
            // with the summoner is the taming fight, and the loyal ones helping is the point.
            Summoned attackerTag = commandBuffer.getComponent(attacker, Summoned.getComponentType());
            if (attackerTag != null && attackerTag.tamed && attackerTag.isOwnedBy(SummonSystems.uuidOf(store, owner)))
                return;

            SummonTames.forEachRow(commandBuffer, owner, record ->
            {
                // Read once per kind: the standing order belongs to the relationship.
                if (!record.defendOwner || !record.hasLive()) return;

                record.forEachLive(commandBuffer, null, summon ->
                {
                    // The attacker is one of their own untamed summons: never order it onto itself.
                    if (summon.getIndex() == attacker.getIndex()) return;

                    Summoned tag = commandBuffer.getComponent(summon, Summoned.getComponentType());
                    if (tag == null || !tag.tamed) return;
                    SummonOrders.attack(commandBuffer, summon, attacker);
                });
            });
        }
    }

    /**
     * Keeps the owner's ledger honest when a summon leaves the world for any reason; removal is the one
     * event every ending shares. Does not count deaths: {@link RemoveReason} has no death value, and
     * unloads arrive as {@code REMOVE} too. {@link Fell} watches deaths.
     */
    public static final class Sweep extends RefSystem<EntityStore>
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(Summoned.getComponentType());
        }

        @Override
        public void onEntityAdded(@Nonnull Ref<EntityStore> ref, @Nonnull AddReason reason,
                                  @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {}

        @Override
        public void onEntityRemove(@Nonnull Ref<EntityStore> ref, @Nonnull RemoveReason reason,
                                   @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Summoned tag = store.getComponent(ref, Summoned.getComponentType());
            if (tag == null) return;

            Ref<EntityStore> owner = tag.owner(store);
            if (owner == null) return;

            UUIDComponent uuid = store.getComponent(ref, UUIDComponent.getComponentType());
            if (uuid == null) return;

            SummonTames.removeLive(commandBuffer, owner, tag.abilityId, uuid.getUuid());
            armRecast(store, commandBuffer, owner, tag.abilityId);

            // The mark comes off with the last body, so the damage systems stop selecting the owner.
            // tryRemove: a pack wiped in one tick arrives once per body, and a queued removal is
            // invisible to getComponent.
            if (!SummonTames.hasAnyLive(commandBuffer, owner))
                commandBuffer.tryRemoveComponent(owner, Summoner.getComponentType());
        }

        /**
         * Starts the summon's recast if it declared one and this was the last of its kind standing.
         * Here, so every way a summon can go (dismissed, killed, timed out, evicted, unloaded) owes the
         * wait. The record is read after {@code removeLive}, so only the body that empties the row arms
         * it. Writes the ability's own cooldown row, which {@code CooldownView} and {@code RecastGate}
         * read.
         */
        private static void armRecast(@Nonnull Store<EntityStore> store,
                                      @Nonnull CommandBuffer<EntityStore> commandBuffer,
                                      @Nonnull Ref<EntityStore> owner, @Nullable String abilityId)
        {
            if (abilityId == null || abilityId.isEmpty()) return;

            TameRecord record = SummonTames.find(commandBuffer, owner, abilityId);
            if (record == null || record.recastSeconds <= 0.0f || record.hasLive()) return;

            long tick = store.getExternalData().getWorld().getTick();
            int tps = Math.max(1, store.getExternalData().getWorld().getTps());

            // PendingAttach: several kinds wiped together would otherwise attach twice. A pool of one
            // with no trickle is a plain lockout.
            AbilityCooldownsComponent cooldowns = PendingAttach.attach(commandBuffer, owner,
                AbilityCooldownsComponent.getComponentType(), AbilityCooldownsComponent::new, tick);
            if (cooldowns == null) return;

            cooldowns.spend(CooldownKeys.ability(abilityId), 1, record.recastSeconds,
                0.0f, 0.0f, null, tick, tps);
        }
    }

    /**
     * Counts a summon that actually died on its owner's record for that kind, and optionally untames it
     * ({@code LoseOnDeath}). A death, not a removal: recalls, unloads, cap evictions and upkeep
     * removals ({@code SummonSystems.Upkeep}) do not count.
     */
    public static final class Fell extends DeathSystems.OnDeathSystem
    {
        @Nonnull
        private final Query<EntityStore> query = Archetype.of(Summoned.getComponentType());

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return this.query;
        }

        @Override
        public void onComponentAdded(@Nonnull Ref<EntityStore> ref, @Nonnull DeathComponent death,
                                     @Nonnull Store<EntityStore> store,
                                     @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Summoned tag = store.getComponent(ref, Summoned.getComponentType());
            if (tag == null || tag.abilityId.isEmpty()) return;

            Ref<EntityStore> owner = tag.owner(store);
            if (owner == null) return;

            TameRecord record = SummonTames.find(store, owner, tag.abilityId);
            if (record == null) return;

            record.timesFallen++;

            // Untamed rather than lost, so the owner can win it back the same way; the "how it was
            // won" type goes with the relationship.
            if (!tag.loseTameOnDeath || !record.tamed) return;

            record.tamed = false;
            record.type = "";
        }
    }
}
