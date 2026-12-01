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
import me.antir.abilityframework.builtin.ability.components.AbilityUnlocksComponent;
import me.antir.abilityframework.builtin.ability.data.unlock.Unlocking;
import me.antir.abilityframework.builtin.ability.data.unlock.Unlocks;

import javax.annotation.Nonnull;

/**
 * The polled fallback tier of the unlock layer: re-tests requirements that have no change signal to
 * wake them.
 *
 * <ul>
 * <li>Only entities with an {@link AbilityUnlocksComponent} (something waiting) are visited, and an
 *     empty {@link Unlocks#polled()} short-circuits everything.</li>
 * <li>Coarse interval: nothing announces these, so there is no latency budget.</li>
 * <li>{@code "Auto": true} gates are never swept (no claim row to find them by); they must be
 *     signal-driven, which the compiler enforces.</li>
 * </ul>
 */
public final class UnlockSystems
{
    private UnlockSystems() {}

    /**
     * Re-tests the claims of entities waiting on something nothing announces, staggered by chunk index
     * (an entity migrating chunks may skip or repeat an interval, which is harmless here).
     */
    public static final class Sweep extends EntityTickingSystem<EntityStore>
    {
        /** Ticks between sweeps of one entity. */
        private static final int INTERVAL = 20;

        private static final ComponentType<EntityStore, AbilityUnlocksComponent> UNLOCKS_COMPONENT_TYPE = AbilityUnlocksComponent.getComponentType();

        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(UNLOCKS_COMPONENT_TYPE);
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            // Nothing in the loaded content is polled: the whole tier is inert.
            if (Unlocks.polled().length == 0) return;

            AbilityUnlocksComponent unlocks = chunk.getComponent(entityIdx, UNLOCKS_COMPONENT_TYPE);
            if (unlocks == null || unlocks.isEmpty()) return;

            long tick = store.getExternalData().getWorld().getTick();
            if ((tick + entityIdx) % INTERVAL != 0) return;

            Ref<EntityStore> self = chunk.getReferenceTo(entityIdx);
            Unlocking.settle(commandBuffer, self, tick);
        }
    }
}
