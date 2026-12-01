package me.antir.abilityframework.builtin.ability3.systems.construct.projectile;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.system.EcsEvent;
import com.hypixel.hytale.component.system.WorldEventSystem;
import com.hypixel.hytale.component.system.tick.TickingSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.resource.ConstructActionStage;

import javax.annotation.Nonnull;

/**
 * Drains the shared {@link ConstructActionStage} at the projectile system's slot in the tick, so a
 * parallel-mode sweep's hit/tick lists run on the world thread in the same tick — and at the same
 * point sequential mode would have run them inline. Registered immediately after
 * {@link AbilityProjectileSystem}.
 *
 * <p>A sibling drain runs earlier for the construct systems. Both poll the SAME queue: the engine
 * keys system registration by class, so one drain per registration point is the only way to be in
 * two places in the tick — but the queue and the execution semantics are shared. Idle cost: one
 * resource read and one isEmpty per tick.
 */
public class ProjectileActionDrainSystem extends TickingSystem<EntityStore>
{
    /** Stateless marker; reused to keep the per-tick path allocation-free. */
    public static final class DrainEvent extends EcsEvent
    {
        static final DrainEvent INSTANCE = new DrainEvent();
    }

    @Override
    public void tick(float deltaTime, int systemIndex, @Nonnull Store<EntityStore> store)
    {
        ConstructActionStage stage = store.getResource(ConstructActionStage.getResourceType());
        if (!stage.isEmpty()) store.invoke(DrainEvent.INSTANCE);
    }

    /** The command-buffer side of the drain: ticking systems get no command buffer, world events do. */
    public static class DrainEventSystem extends WorldEventSystem<EntityStore, DrainEvent>
    {
        public DrainEventSystem()
        {
            super(DrainEvent.class);
        }

        @Override
        public void handle(@Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull DrainEvent event)
        {
            ConstructActionStage.drain(store, commandBuffer, store.getResource(ConstructActionStage.getResourceType()));
        }
    }
}
