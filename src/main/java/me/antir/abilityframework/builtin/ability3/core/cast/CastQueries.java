package me.antir.abilityframework.builtin.ability3.core.cast;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.runtime.CastState;
import me.antir.abilityframework.builtin.ability3.component.runtime.Runners;
import me.antir.abilityframework.builtin.ability3.core.runner.Runner;

/**
 * The questions that span BOTH live containers. Lane-taking work lives in {@link CastState} and
 * detached installs in {@link Runners}, but "is this entity channeling" does not care which — so
 * asking it in one place is what keeps the split from leaking into every caller.
 */
public final class CastQueries
{
    private CastQueries() {}

    /** Whether the entity is sustaining anything channel-shaped — a cast's channel segment or a Channel action. */
    public static boolean isChanneling(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity)
    {
        CastState casts = accessor.getComponent(entity, CastState.getComponentType());
        if (casts != null && casts.isChanneling()) return true;
        Runners runners = accessor.getComponent(entity, Runners.getComponentType());
        return runners != null && runners.isChanneling();
    }

    /** Whether the entity is in a cast wind-up (the NPC advisor's "is it telegraphing?" question). */
    public static boolean isWindingUp(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity)
    {
        CastState casts = accessor.getComponent(entity, CastState.getComponentType());
        if (casts != null)
        {
            for (int i = 0; i < casts.count(); i++)
            {
                Cast cast = casts.at(i);
                if (!cast.isEnding() && cast.isWindingUp()) return true;
            }
        }
        Runners runners = accessor.getComponent(entity, Runners.getComponentType());
        if (runners == null) return false;
        for (int i = 0; i < runners.count(); i++)
        {
            Runner runner = runners.at(i);
            if (!runner.isEnding() && runner.kind == Runner.KIND_WINDUP) return true;
        }
        return false;
    }

    /** Whether anything at all is live on the entity (either container). */
    public static boolean isBusy(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity)
    {
        CastState casts = accessor.getComponent(entity, CastState.getComponentType());
        if (casts != null && !casts.isEmpty()) return true;
        Runners runners = accessor.getComponent(entity, Runners.getComponentType());
        return runners != null && !runners.isEmpty();
    }

    /**
     * Ends the channel-shaped work belonging to {@code abilityId} by deadlining it, so it
     * COMPLETES on the next tick (its continuation still runs) rather than being interrupted.
     *
     * @param heldOnly restrict to entries opened through the HELD door — a slot button releasing
     *                 its press must not cut short a TIMED channel of the same ability that some
     *                 other door started
     * @return whether anything was actually deadlined
     */
    public static boolean endChannels(Store<EntityStore> store, Ref<EntityStore> caster, String abilityId, boolean heldOnly)
    {
        long tick = store.getExternalData().getWorld().getTick();
        boolean ended = false;
        CastState casts = store.getComponent(caster, CastState.getComponentType());
        if (casts != null)
        {
            for (int i = 0; i < casts.count(); i++)
            {
                Cast cast = casts.at(i);
                if (cast.isEnding() || cast.program == null || !cast.program.id.equalsIgnoreCase(abilityId)) continue;
                if (heldOnly && !cast.isHeld()) continue;
                if (!cast.isChanneling()) continue;
                cast.endTick = tick;
                ended = true;
            }
        }
        // Side-channels have no HELD door of their own, so a held release never addresses them.
        if (heldOnly) return ended;
        Runners runners = store.getComponent(caster, Runners.getComponentType());
        if (runners == null) return ended;
        for (int i = 0; i < runners.count(); i++)
        {
            Runner runner = runners.at(i);
            if (runner.isEnding() || runner.program == null || runner.kind != Runner.KIND_CHANNEL) continue;
            if (!runner.program.id.equalsIgnoreCase(abilityId)) continue;
            runner.endTick = tick;
            ended = true;
        }
        return ended;
    }
}
