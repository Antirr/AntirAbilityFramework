package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.api.events.CastRequest;
import me.antir.abilityframework.builtin.ability.components.AbilityLoadoutComponent;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.CastableViewComponent;
import me.antir.abilityframework.builtin.ability.data.loadout.LoadoutBar;
import me.antir.abilityframework.components.PendingAttach;

import javax.annotation.Nonnull;

/**
 * The one place castability is asked for readouts. Cached in {@link CastableViewComponent} because a
 * probe needs a {@code CommandBuffer} and the draw sites mostly do not have one.
 */
public final class CastableSystems
{
    private CastableSystems() {}

    /** Installs the sweep. Must run after the module has registered its components. */
    public static void register(ComponentRegistryProxy<EntityStore> entityRegistry) {
        entityRegistry.registerSystem(new Sweep());
    }

    /**
     * Re-probes each player's loadout slots and whatever abilities a readout has named, on a cadence.
     * Players only: the cache exists to be drawn, and NPCs probe fresh through {@code NpcAbilities}.
     */
    public static final class Sweep extends EntityTickingSystem<EntityStore>
    {
        /** Ticks between sweeps, matching the loadout HUD cadence. Volatile so it can be tuned at runtime. */
        public static volatile int interval = 3;

        private static final Query<EntityStore> QUERY = Archetype.of(PlayerRef.getComponentType());

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return QUERY;
        }

        @Override
        public void tick(float deltaTime, int index, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            long tick = store.getExternalData().getWorld().getTick();
            int every = interval;
            if (every <= 0 || tick % every != 0) return;

            Ref<EntityStore> ref = chunk.getReferenceTo(index);
            if (!ref.isValid()) return;

            // Attached for every player: the readers (repaint path, wheel) have no buffer to attach it.
            CastableViewComponent view = PendingAttach.attach(commandBuffer, ref, CastableViewComponent.getComponentType(), CastableViewComponent::new, tick);
            if (view == null) return;

            sweepSlots(store, commandBuffer, ref, view, tick);
            sweepWatches(store, commandBuffer, ref, view);
            view.expireWatches(tick);
        }

        /**
         * Probes by slot, so the answer matches a bar press (loadout resolve plus full learned gate).
         * Naming the ability would mark the request fixed.
         */
        private static void sweepSlots(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref, CastableViewComponent view, long tick)
        {
            AbilityLoadoutComponent loadout = store.getComponent(ref, AbilityLoadoutComponent.getComponentType());
            LoadoutBar bar = loadout != null ? loadout.activeBar() : null;
            if (bar == null)
            {
                view.beginSweep(0, tick);
                return;
            }

            int slots = bar.capacity();
            view.beginSweep(slots, tick);

            for (int slot = 0; slot < slots; slot++)
            {
                // An empty slot is not locked: a dark tile over nothing reads as a loss.
                if (bar.slot(slot).isNone())
                {
                    view.clearSlot(slot);
                    continue;
                }

                CastRequest probe = AbilitySystems.precheck(store, commandBuffer, ref, null, slot);
                view.setSlot(slot, probe.castable(), probe.blocked(), probe.remaining());
            }
        }

        /** Probes named abilities by name (fixed), matching the press a wheel slice makes. */
        private static void sweepWatches(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref, CastableViewComponent view)
        {
            for (int i = 0; i < view.watchCount(); i++)
            {
                CastRequest probe = AbilitySystems.precheck(store, commandBuffer, ref, view.watchId(i), -1);
                view.setWatch(i, probe.castable(), probe.blocked());
            }
        }
    }
}
