package me.antir.abilityframework.builtin.ability3.component.runtime;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.component.AbilityUnlocks;
import me.antir.abilityframework.builtin.ability3.component.ResolvedSlots;

/**
 * A one-tick "this entity joined with stances to put back" tag — no fields, no codec, gone
 * again by the end of the tick it is honoured on.
 *
 * <p>It exists because the two halves of the restore live on opposite sides of an engine
 * seam. {@code onPlayerJoin} is WHEN the work should happen and has a {@link
 * com.hypixel.hytale.component.Store}; installing a runner needs a {@link
 * com.hypixel.hytale.component.CommandBuffer}, which only a system tick hands out (the
 * engine's is {@code protected}, so one cannot simply be made). The tag carries the decision
 * across that seam, and because it is the RestoreSystem's whole query, the system is idle for
 * every entity that did not just rejoin holding something — rather than paying a per-player
 * check every tick forever.
 *
 * <p>Transient by construction: registered with a supplier and no codec, like
 * {@link ResolvedSlots} and {@link AbilityUnlocks}. The durable half is
 * the restore list decoded onto {@code CastState}.
 */
public class PendingChannelRestore implements Component<EntityStore>
{
    public static ComponentType<EntityStore, PendingChannelRestore> getComponentType() {
        return AbilitiesModule.pendingChannelRestoreType();
    }

    @Override
    public Component<EntityStore> clone() {
        return new PendingChannelRestore();
    }
}
