package me.antir.abilityframework.builtin.ability3.data;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.Marker.GrippedEntity;
import me.antir.abilityframework.builtin.ability3.component.runtime.CastState;
import me.antir.abilityframework.builtin.ability3.component.runtime.Runners;
import me.antir.abilityframework.builtin.ability3.core.cast.Cast;
import me.antir.abilityframework.builtin.ability3.core.cast.CastOps;
import me.antir.abilityframework.builtin.ability3.core.runner.Lanes;
import me.antir.abilityframework.builtin.ability3.core.runner.Runner;
import me.antir.abilityframework.builtin.ability3.core.runner.RunnerOps;

/**
 * PROTOTYPE grab helpers. The Held (hold-in-front) channel is installed on the VICTIM as a foreign
 * runner anchored to whatever runner was current when it spawned — which, spawned as a sibling of the
 * Grip channel, is the cast/move runner, NOT the Grip lane. So {@code StopRunners "Grip"} does not
 * cascade to it. The throw and release therefore stop the victim's Held lane DIRECTLY (they hold the
 * victim ref via {@link GrippedEntity}), the deterministic teardown instead of relying on anchoring.
 */
public final class GripOps
{
    /**
     * The lane a grab's CASTER-side channel runs on, by convention across every grab (the victim-side
     * hold channel is {@link #HELD_LANE}). Authored in the ability JSON as {@code "Lane": "Grip"}; named
     * here so the watchdog can end a stranded grip without the JSON having to remember to.
     */
    public static final String GRIP_LANE = "Grip";
    /** The lane a grab's VICTIM-side hold-in-front channel runs on. */
    public static final String HELD_LANE = "Held";

    private GripOps() {}

    /** Ends every non-ending runner on {@code entity} whose lane matches {@code laneName} (fires their OnEnd). */
    public static void stopLane(AbilityContext ctx, Ref<EntityStore> entity, String laneName) {
        stopLane(ctx.store, ctx.commandBuffer, entity, laneName);
    }

    /**
     * Store-level {@link #stopLane(AbilityContext, Ref, String)} — the same teardown from a SYSTEM tick,
     * where there is no {@link AbilityContext} to hand around.
     */
    public static void stopLane(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                Ref<EntityStore> entity, String laneName)
    {
        if (entity == null || !entity.isValid()) return;
        int lane = Lanes.idOrNone(laneName);
        if (lane == Lanes.NONE) return; // never authored anywhere — nothing can be on it
        // A lane excludes across the whole entity, so clearing one has to clear both containers.
        CastState casts = commandBuffer.getComponent(entity, CastState.getComponentType());
        if (casts != null)
        {
            for (int i = casts.count() - 1; i >= 0; i--)
            {
                if (i >= casts.count()) continue;
                Cast cast = casts.at(i);
                if (cast == null || cast.isEnding() || cast.lane != lane) continue;
                CastOps.end(store, commandBuffer, entity, casts, cast, RunnerOps.END_INTERRUPT);
            }
        }
        Runners comp = commandBuffer.getComponent(entity, Runners.getComponentType());
        if (comp == null || comp.isEmpty()) return;
        for (int i = comp.count() - 1; i >= 0; i--)
        {
            if (i >= comp.count()) continue;
            Runner runner = comp.at(i);
            if (runner == null || runner.isEnding() || runner.lane != lane) continue;
            RunnerOps.end(store, commandBuffer, entity, comp, runner, RunnerOps.END_INTERRUPT);
        }
    }
}
