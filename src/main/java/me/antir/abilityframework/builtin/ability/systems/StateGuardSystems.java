package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.AbilityStorageComponent;
import me.antir.abilityframework.builtin.ability.data.LearnedAbility;
import me.antir.abilityframework.builtin.ability.data.program.AbilityStates;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityPrograms;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;

import javax.annotation.Nonnull;

/**
 * Drops an owner out of a stance whose {@code While} no longer holds (e.g. a grabbed Blue expired in
 * hand), within a quarter second and with the technique's exit hooks firing, instead of at the next
 * press. It asks the same question {@link AbilityStates#settle} answers on the press path; nothing is
 * tracked. Rows in their default stance are skipped on a string check, so unguarded owners cost little.
 */
public final class StateGuardSystems
{
    private StateGuardSystems() {}

    /** Re-asks the {@code While} of every stance an entity stands in, staggered by entity index. */
    public static final class Sweep extends EntityTickingSystem<EntityStore>
    {
        /** Ticks between sweeps of one entity: short, since a stale stance mid-fight must end promptly. */
        private static final int INTERVAL = 5;

        private static final ComponentType<EntityStore, AbilityStorageComponent> STORAGE_COMPONENT_TYPE =
            AbilityStorageComponent.getComponentType();

        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(STORAGE_COMPONENT_TYPE);
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            AbilityStorageComponent storage = chunk.getComponent(entityIdx, STORAGE_COMPONENT_TYPE);
            if (storage == null || storage.isEmpty()) return;

            World world = store.getExternalData().getWorld();
            long tick = world.getTick();
            if ((tick + entityIdx) % INTERVAL != 0) return;

            Ref<EntityStore> self = chunk.getReferenceTo(entityIdx);
            int tps = world.getTps();

            // The live array: a transition may replace it, so the length is re-read and a moved row is
            // caught next sweep (settle is idempotent).
            for (int i = 0; i < storage.getCount(); i++)
            {
                LearnedAbility row = storage.rowAt(i);
                // An empty state is the default, which cannot be guarded (compile error), so skip it.
                if (row == null || row.state().isEmpty()) continue;

                ProgramRegistry.Compiled compiled = AbilityPrograms.of(commandBuffer, self, row.key(), tick, tps);
                if (compiled == null || !compiled.states().anyGuarded()) continue;

                AbilityStates.settle(commandBuffer, self, row.key(), compiled, tick, tps);
            }
        }
    }
}
