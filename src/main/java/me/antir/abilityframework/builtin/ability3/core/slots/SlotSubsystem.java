package me.antir.abilityframework.builtin.ability3.core.slots;

import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

/**
 * Framework bootstrap for the held-item ability-loadout subsystem: registers the {@link SlotHeldState}
 * scratch component and the {@link SlotHeldSystem} watcher that keeps a player's active loadout bar aligned
 * to the slot item they hold. The {@link SlotActivateInteraction}/{@link SlotCycleInteraction} codecs are
 * wired from the host plugin's interaction-registration block.
 *
 * <p>This registers only the generic machinery — it carries no bar names, item ids or groups. A content
 * plugin describes its concrete layout as {@link SlotGroup}s and registers them with
 * {@link SlotLayoutRegistry}; with nothing registered the watcher simply no-ops.
 */
public final class SlotSubsystem
{
    private static boolean bootstrapped;

    private SlotSubsystem() {}

    public static synchronized void register(ComponentRegistryProxy<EntityStore> entityStore)
    {
        if (bootstrapped) return;
        bootstrapped = true;

        SlotHeldState.setComponentType(entityStore.registerComponent(SlotHeldState.class, SlotHeldState::new));
        entityStore.registerSystem(new SlotHeldSystem());

        // Loadout-change observer seam (LoadoutSync): the watcher drains AbilityLoadout's dirty flag and
        // publishes old->new detail for HUD/menu code. Registered here rather than gated on content
        // because the flag must be drained on every loadout, listeners or not.
        LoadoutWatchState.setComponentType(entityStore.registerComponent(LoadoutWatchState.class, LoadoutWatchState::new));
        entityStore.registerSystem(new LoadoutSyncSystem());
    }
}
