package me.antir.abilityframework.builtin.ability3.systems.construct;

import com.hypixel.hytale.component.*;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.Reservoir;
import me.antir.abilityframework.builtin.ability3.component.runtime.Suspension;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ConstructActions;
import me.antir.abilityframework.builtin.ability3.core.runner.SuspensionOps;

import javax.annotation.Nonnull;

/**
 * Watches reservoirs for threshold and empty crossings (one analytic evaluation per
 * construct per tick — constructs number dozens, not ten-thousands; wheel-predicted
 * crossings remain a future optimization). Paused reservoirs (Suspension RESERVOIR
 * channel) hold their value, so crossings simply stop happening.
 */
public class ReservoirSystem extends EntityTickingSystem<EntityStore>
{
    @Override
    public Query<EntityStore> getQuery() {
        return Archetype.of(Construct.getComponentType(), Reservoir.getComponentType());
    }

    @Override
    public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                     @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        Reservoir reservoir = archetypeChunk.getComponent(entityIdx, Reservoir.getComponentType());
        if (reservoir == null) return;

        World world = store.getExternalData().getWorld();
        float value = reservoir.current(world.getTick(), world.getTps());
        float previous = reservoir.watchedValue();
        reservoir.setWatchedValue(value);
        if (Float.isNaN(previous) || previous == value) return;

        Ref<EntityStore> construct = archetypeChunk.getReferenceTo(entityIdx);
        Reservoir.Threshold[] thresholds = reservoir.thresholds();
        if (thresholds.length > 0 && reservoir.program() != null)
        {
            for (Reservoir.Threshold threshold : thresholds)
            {
                boolean crossed = threshold.falling
                    ? previous > threshold.at && value <= threshold.at
                    : previous < threshold.at && value >= threshold.at;
                if (crossed) ConstructActions.run(store, commandBuffer, construct, reservoir.program(), threshold.actions, null);
            }
        }

        if (value <= 0.0f && previous > 0.0f)
        {
            switch (reservoir.onEmpty())
            {
                case Despawn -> commandBuffer.removeEntity(construct, RemoveReason.REMOVE);
                case Suspend -> SuspensionOps.suspend(commandBuffer, construct,
                        Suspension.MOTION | Suspension.ACTIONS | Suspension.BEHAVIORS,
                                world.getTick(), world.getTps());
                default -> {}
            }
        }
    }
}
