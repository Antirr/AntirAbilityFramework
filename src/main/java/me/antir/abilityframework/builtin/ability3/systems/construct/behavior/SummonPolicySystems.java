package me.antir.abilityframework.builtin.ability3.systems.construct.behavior;

import com.hypixel.hytale.component.*;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.RefSystem;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathSystems;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.SummonTracker;
import me.antir.abilityframework.builtin.ability3.core.spawn.OwnerLostPolicy;
import me.antir.abilityframework.builtin.ability3.core.spawn.SpawnStrategies;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Owner-loss + leash policies (design doc 8.9). Death hooks the engine DeathComponent
 * add; logout/removal hooks the owner entity leaving the store. Both scan only
 * SummonTracker holders — entities that never summoned cost nothing.
 */
public final class SummonPolicySystems
{
    private SummonPolicySystems() {}

    private static void onOwnerLost(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, SummonTracker tracker)
    {
        tracker.forEach(store, summon ->
        {
            Construct tag = store.getComponent(summon, Construct.getComponentType());
            if (tag == null) return;
            OwnerLostPolicy policy = SpawnStrategies.OWNER_LOST_POLICIES.get(tag.ownerLostPolicy);
            if (policy != null) policy.onOwnerLost(store, commandBuffer, summon);
        });
    }

    /** Owner died: apply each summon's OnOwnerDeath policy. */
    public static class OwnerDeathSystem extends DeathSystems.OnDeathSystem
    {
        // SummonTracker alone: the dying entity is the OWNER, and an owner is normally a player or
        // NPC that carries no Construct of its own — requiring one here meant player death never
        // reached this system at all, so no summon ever left with its caster.
        @Override
        public Query<EntityStore> getQuery() {
            return SummonTracker.getComponentType();
        }

        @Override
        public void onComponentAdded(@Nonnull Ref<EntityStore> ref, @Nonnull DeathComponent component,
                                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            SummonTracker tracker = store.getComponent(ref, SummonTracker.getComponentType());
            if (tracker != null) onOwnerLost(store, commandBuffer, tracker);
        }

        @Override
        public void onComponentSet(@Nonnull Ref<EntityStore> ref, @Nullable DeathComponent previous,
                                   @Nonnull DeathComponent next, @Nonnull Store<EntityStore> store,
                                   @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {}

        @Override
        public void onComponentRemoved(@Nonnull Ref<EntityStore> ref, @Nonnull DeathComponent component,
                                       @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {}
    }

    /** Owner left the store (logout, removal): same policy. */
    public static class OwnerGoneSystem extends RefSystem<EntityStore>
    {
        @Override
        public Query<EntityStore> getQuery() {
            return SummonTracker.getComponentType();
        }

        @Override
        public void onEntityAdded(@Nonnull Ref<EntityStore> ref, @Nonnull AddReason reason,
                                  @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {}

        @Override
        public void onEntityRemove(@Nonnull Ref<EntityStore> ref, @Nonnull RemoveReason reason,
                                   @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            SummonTracker tracker = store.getComponent(ref, SummonTracker.getComponentType());
            if (tracker != null) onOwnerLost(store, commandBuffer, tracker);
        }
    }

    /** Slow staggered leash check (~1 Hz per construct): too far → teleport back. */
    public static class SummonLeashSystem extends EntityTickingSystem<EntityStore>
    {
        private static final int CHECK_INTERVAL_TICKS = 32;

        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(Construct.getComponentType());
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Construct tag = archetypeChunk.getComponent(entityIdx, Construct.getComponentType());
            if (tag == null || tag.leashRange <= 0.0f) return;

            Ref<EntityStore> construct = archetypeChunk.getReferenceTo(entityIdx);
            long tick = store.getExternalData().getWorld().getTick();
            if ((tick + (construct.getIndex() & 31)) % CHECK_INTERVAL_TICKS != 0) return;

            Ref<EntityStore> owner = tag.owner(store);
            if (owner == null || !owner.isValid()) return;

            TransformComponent constructTransform = commandBuffer.getComponent(construct, TransformComponent.getComponentType());
            TransformComponent ownerTransform = commandBuffer.getComponent(owner, TransformComponent.getComponentType());
            if (constructTransform == null || ownerTransform == null) return;

            if (constructTransform.getPosition().distanceSquared(ownerTransform.getPosition()) > (double) tag.leashRange * tag.leashRange)
            {
                constructTransform.teleportPosition(ownerTransform.getPosition());
            }
        }
    }
}
