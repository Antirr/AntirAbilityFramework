package me.antir.abilityframework.builtin.ability3.core.runner;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.DespawnComponent;
import com.hypixel.hytale.server.core.modules.time.TimeResource;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.runtime.Suspension;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.Reservoir;
import me.antir.abilityframework.builtin.ability3.component.resource.PendingComponents;

import java.time.Duration;
import java.time.Instant;

/**
 * Mask transitions with their side effects (design doc 8.4): RESERVOIR pauses re-anchor
 * the analytic value; TIMELINE banks the engine DespawnComponent's remaining lifetime
 * and restores it on resume. Component removed when the mask empties (absence = fast path).
 */
public final class SuspensionOps
{
    public enum Op
    {
        SUSPEND,
        RESUME,
        TOGGLE
    }

    private SuspensionOps() {}

    public static void suspend(CommandBuffer<EntityStore> commands, Ref<EntityStore> target, int channels, long tick, int tps)
    {
        change(commands, target, channels, tick, tps, Op.SUSPEND);
    }

    public static void resume(CommandBuffer<EntityStore> commands, Ref<EntityStore> target, int channels, long tick, int tps)
    {
        change(commands, target, channels, tick, tps, Op.RESUME);
    }

    public static void toggle(CommandBuffer<EntityStore> commands, Ref<EntityStore> target, int channels, long tick, int tps)
    {
        change(commands, target, channels, tick, tps, Op.TOGGLE);
    }

    public static void change(CommandBuffer<EntityStore> commands, Ref<EntityStore> target, int channels, long tick, int tps, Op op)
    {
        Suspension suspension = commands.getComponent(target, Suspension.getComponentType());
        int oldMask = suspension != null ? suspension.mask() : 0;
        int newMask = switch (op)
        {
            case SUSPEND -> oldMask | channels;
            case RESUME -> oldMask & ~channels;
            case TOGGLE -> oldMask ^ channels;
        };
        if (newMask == oldMask) return;

        if (suspension == null) suspension = commands.getResource(PendingComponents.getResourceType())
            .ensure(commands, target, Suspension.getComponentType(), tick);

        int gained = newMask & ~oldMask;
        int lost = oldMask & ~newMask;

        if ((gained & Suspension.RESERVOIR) != 0)
        {
            Reservoir reservoir = commands.getComponent(target, Reservoir.getComponentType());
            if (reservoir != null) reservoir.pause(tick, tps);
        }
        if ((lost & Suspension.RESERVOIR) != 0)
        {
            Reservoir reservoir = commands.getComponent(target, Reservoir.getComponentType());
            if (reservoir != null) reservoir.resume(tick);
        }

        if ((gained & Suspension.TIMELINE) != 0)
        {
            DespawnComponent despawn = commands.getComponent(target, DespawnComponent.getComponentType());
            Instant at = despawn != null ? despawn.getDespawn() : null;
            if (at != null)
            {
                TimeResource time = commands.getResource(TimeResource.getResourceType());
                float remaining = Duration.between(time.getNow(), at).toMillis() / 1000.0f;
                suspension.setPausedLifetimeSeconds(Math.max(0.0f, remaining));
                commands.tryRemoveComponent(target, DespawnComponent.getComponentType());
            }
        }
        if ((lost & Suspension.TIMELINE) != 0 && suspension.pausedLifetimeSeconds() >= 0.0f)
        {
            TimeResource time = commands.getResource(TimeResource.getResourceType());
            DespawnComponent despawn = commands.getComponent(target, DespawnComponent.getComponentType());
            if (despawn == null) despawn = commands.getResource(PendingComponents.getResourceType())
                .ensure(commands, target, DespawnComponent.getComponentType(), tick);
            despawn.setDespawnTo(time.getNow(), suspension.pausedLifetimeSeconds());
            suspension.setPausedLifetimeSeconds(-1.0f);
        }

        if (newMask == 0) commands.tryRemoveComponent(target, Suspension.getComponentType());
        else suspension.setMask(newMask);
    }
}
