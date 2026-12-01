package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Reservoir;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.constructEntity.ConstructEntityDefinition;
import me.antir.abilityframework.builtin.ability.data.constructEntity.EndReason;
import me.antir.abilityframework.builtin.ability.data.registry.ConstructEntityRegistry;
import me.antir.abilityframework.builtin.ability.data.constructEntity.reservoir.ReservoirDefinition;
import me.antir.abilityframework.builtin.ability.data.constructEntity.reservoir.Threshold;

import javax.annotation.Nonnull;

/**
 * Watches every {@link Reservoir} for threshold crossings. The value itself is computed lazily, but a
 * threshold or {@code OnEmpty} policy must fire when it happens, not at the next read.
 *
 * <ul>
 * <li>Definitions with nothing to watch are skipped ({@link ReservoirDefinition#needsWatching}).</li>
 * <li>Every pass writes the integrated value back through {@code Reservoir.set}, so
 *     {@code cloneSerializable} saves the current value, not the one it was spawned with.</li>
 * </ul>
 */
public final class ReservoirSystems
{
    private static final ComponentType<EntityStore, Reservoir> RESERVOIR_TYPE = Reservoir.getComponentType();
    private static final ComponentType<EntityStore, ConstructEntity> CONSTRUCT_TYPE = ConstructEntity.getComponentType();

    private ReservoirSystems() {}

    /** Integrates, re-anchors, and fires whatever the move crossed. */
    public static final class Watch extends EntityTickingSystem<EntityStore>
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(RESERVOIR_TYPE, CONSTRUCT_TYPE);
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Reservoir reservoir = chunk.getComponent(entityIdx, RESERVOIR_TYPE);
            if (reservoir == null) return;

            ConstructEntity construct = chunk.getComponent(entityIdx, CONSTRUCT_TYPE);
            // A construct already paying out must not be ended again by running dry during its collapse.
            if (construct == null || construct.ended) return;

            ReservoirDefinition definition = reservoir.definition();
            if (definition == null || !definition.needsWatching()) return;

            long tick = store.getExternalData().getWorld().getTick();
            int tps = store.getExternalData().getWorld().getTps();

            // Restore the anchor tick first, or the first read integrates from Long.MIN_VALUE and a dome
            // off disk is empty before it loads.
            reservoir.restoreAnchor(tick);

            float was = reservoir.watched;
            float now = reservoir.current(tick, tps);

            // Re-anchored even when nothing crossed, so a save encodes the current value.
            reservoir.set(now, tick, tps);
            reservoir.watched = now;

            if (Float.isNaN(was) || was == now) return;

            Ref<EntityStore> self = chunk.getReferenceTo(entityIdx);

            AbilityContext ctx = null;
            for (Threshold threshold : definition.thresholds())
            {
                if (!threshold.crossed(was, now)) continue;

                // Built lazily and shared: most passes cross nothing.
                if (ctx == null)
                    ctx = AbilitySystems.contextOn(commandBuffer, self, Program.EMPTY, construct.level, tick, tps);
                threshold.actions().run(ctx);
            }

            if (now > 0.0f)
            {
                // Refilled past empty: a held construct starts beating again.
                reservoir.held = false;
                return;
            }

            switch (definition.onEmpty())
            {
                case Reservoir.ON_EMPTY_END ->
                {
                    // Through the framework's teardown (OnEnd, paced collapse, double-pay guard).
                    ConstructEntityDefinition shape = ConstructEntityRegistry.of(construct.def);
                    if (shape != null)
                        ConstructSystems.end(commandBuffer, self, construct, shape, EndReason.DEPLETED, tick, tps);
                }
                case Reservoir.ON_EMPTY_HOLD -> reservoir.held = true;
                default -> { }
            }
        }
    }
}
