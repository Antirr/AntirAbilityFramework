package me.antir.abilityframework.builtin.ability3.core.cast;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.api.cast.CastDispatch;
import me.antir.abilityframework.builtin.ability3.api.cast.CastPhase;
import me.antir.abilityframework.builtin.ability3.api.events.runner.QueuedPressEvent;
import me.antir.abilityframework.builtin.ability3.api.events.runner.RunnerStopEvent;
import me.antir.abilityframework.builtin.ability3.component.runtime.CastState;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.runner.RunnerOps;
import me.antir.abilityframework.builtin.ability3.core.runner.RunnerService;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContextPool;
import me.antir.abilityframework.builtin.ability3.debug.CastTrace;
import me.antir.abilityframework.builtin.ability3.core.runner.Lanes;

/**
 * Start/stop plumbing for {@link CastState} — the cast-side twin of {@code RunnerOps}. The end
 * REASONS are shared with it ({@code RunnerOps.END_*}), because a cascade crosses from one
 * container to the other and a second vocabulary for the same three outcomes would only ever
 * drift.
 */
public final class CastOps
{
    private CastOps() {}

    /**
     * Acquires the lane (across both containers) and installs the cast. On an OK verdict the
     * incumbents an own-lane Replace displaces are interrupted first.
     */
    public static byte tryStart(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                Ref<EntityStore> owner, Cast incoming, byte ownLanePolicy)
    {
        RunnerService service = store.getResource(RunnerService.getResourceType());
        long tick = store.getExternalData().getWorld().getTick();
        if (incoming.lane != Lanes.NONE)
        {
            byte verdict = LaneOps.check(store, commandBuffer, owner, incoming.lane, incoming.band, ownLanePolicy);
            if (verdict != RunnerOps.START_OK) return verdict;
            LaneOps.evict(store, commandBuffer, owner, incoming.lane);
        }
        CastState comp = service.castsFor(commandBuffer, owner, tick, true);
        incoming.startTick = tick;
        comp.add(incoming);
        if (CastTrace.active())
            CastTrace.log(commandBuffer, owner,
                "cast start " + CastTrace.label(incoming)
                    + (incoming.endTick == Long.MAX_VALUE ? " (until stopped)" : ""));
        return RunnerOps.START_OK;
    }

    /**
     * Ends a cast. While the segment callbacks run the cast is flagged ENDING (the occupancy
     * queries treat it as gone, so a continuation may start on the logically-freed lane). A
     * COMPLETE that advanced to another segment leaves the cast LIVE, keeping its lane — the
     * in-place transition the timeline always had, now expressed as segment N -> segment N+1.
     */
    public static void end(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                           Ref<EntityStore> owner, CastState comp, Cast cast, byte reason)
    {
        if (cast.isEnding()) return;
        String was = CastTrace.active() ? CastTrace.label(cast) : null;
        cast.flags |= Cast.FLAG_ENDING;
        boolean done = true;
        try
        {
            if (reason == RunnerOps.END_COMPLETE) done = CastRuntime.complete(store, commandBuffer, owner, cast);
            else if (reason == RunnerOps.END_INTERRUPT) CastRuntime.interrupt(store, commandBuffer, owner, cast);
        }
        finally
        {
            if (!done)
            {
                cast.flags &= ~Cast.FLAG_ENDING; // advanced a segment — still live
                if (was != null)
                    CastTrace.log(commandBuffer, owner, "cast " + was + " -> " + CastTrace.label(cast));
            }
            else
            {
                if (was != null)
                    CastTrace.log(commandBuffer, owner, "cast end " + was + " ("
                        + (reason == RunnerOps.END_COMPLETE ? "complete" : reason == RunnerOps.END_INTERRUPT ? "interrupt" : "abandon")
                        + (cast.depCount > 0 ? ", cascading " + cast.depCount + " dependent(s)" : "") + ")");
                comp.remove(cast);
                // The teardown seam (CastPhase.END): a suspending cast's terminal path, whatever
                // ended it. Announced BEFORE the cascade and the pool release, so a handler still
                // reads a cast that has not been recycled under it — the Cast object goes back to
                // the pool two lines down and is reused by the next press on this world.
                //
                // Deliberately here rather than beside the ACTIVATE stamp in the funnel: a channel
                // ends ticks or minutes after the press that opened it, on an interrupt nobody
                // called, and the funnel is long gone by then.
                AbilityProgram program = cast.program;
                if (program != null)
                    store.getResource(CastDispatch.getResourceType()).run(CastPhase.END, store, commandBuffer, owner,
                        null, program, program.moveRef(cast.moveIndex), cast.castId);
                // Cascade on every terminal path (design 7). Dependents are always foreign RUNNER
                // installs, so the address stays a RunnerStopEvent — a cast can be a parent, never
                // a dependent.
                for (int i = 0; i < cast.depCount; i++)
                {
                    Ref<EntityStore> dependent = cast.depEntity[i];
                    if (dependent != null && dependent.isValid())
                        commandBuffer.invoke(dependent, new RunnerStopEvent(cast.depRunner[i],
                            reason == RunnerOps.END_COMPLETE ? RunnerOps.END_COMPLETE : RunnerOps.END_INTERRUPT));
                }
                store.getResource(RunnerService.getResourceType()).release(cast);
                fireQueuedPress(store, commandBuffer, owner);
                maybeQueueRemoval(commandBuffer, owner, comp);
            }
        }
    }

    /** Ends the live cast with this id, if any (stale ids fizzle — the backstop). */
    public static void endById(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                               Ref<EntityStore> owner, int castId, byte reason)
    {
        CastState comp = commandBuffer.getComponent(owner, CastState.getComponentType());
        if (comp == null) return;
        Cast cast = comp.byId(castId);
        if (cast != null) end(store, commandBuffer, owner, comp, cast, reason);
    }

    /** Ends every live cast (owner despawn sweep — cascades still fire). */
    public static void endAll(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                              Ref<EntityStore> owner, CastState comp, byte reason)
    {
        for (int i = comp.count() - 1; i >= 0; i--)
        {
            if (i >= comp.count()) continue;
            end(store, commandBuffer, owner, comp, comp.at(i), reason);
        }
    }

    /**
     * The blocking entry's end fires the buffered press: the re-dispatch runs the full gate at
     * the sync point, and a press still blocked simply drops. Lives here rather than in either
     * end path because a lane can be freed from EITHER container.
     */
    public static void fireQueuedPress(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> owner)
    {
        CastState comp = commandBuffer.getComponent(owner, CastState.getComponentType());
        if (comp == null) return;
        long tick = store.getExternalData().getWorld().getTick();
        if (!comp.hasQueuedPress(tick)) return;
        commandBuffer.invoke(owner, new QueuedPressEvent(
            comp.queuedAbility(), comp.queuedMoveRef(), comp.queuedOrdinal(),
            comp.queuedChargeSeconds(), comp.queuedForced()));
        comp.clearQueuedPress();
    }

    /**
     * Queues removal of an empty {@link CastState}. The removal RE-CHECKS emptiness when the
     * command executes, so a cast started between queue and consume keeps the component alive.
     */
    public static void maybeQueueRemoval(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> owner, CastState comp)
    {
        if (!comp.isEmpty()) return;
        commandBuffer.run(store ->
        {
            if (!owner.isValid()) return;
            CastState live = store.getComponent(owner, CastState.getComponentType());
            if (live != null && live.isEmpty()) store.removeComponentIfExists(owner, CastState.getComponentType());
        });
    }

    /**
     * A pooled context wired for a cast wake: attribution/level/charge crossed the suspension on
     * the cast's capture fields; the RNG re-derives from (castId, wake tick) so segment N and
     * segment N+1 roll independently. Callers release to the pool in a finally block.
     */
    public static AbilityContext beginWakeContext(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                                  Ref<EntityStore> owner, Cast cast, long tick)
    {
        AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
        AbilityContext ctx = pool.acquire();
        Ref<EntityStore> caster = cast.caster != null && cast.caster.isValid() ? cast.caster : owner;
        ctx.begin(store, commandBuffer, caster, cast.program, cast.level, cast.castId);
        ctx.slot = cast.slot;
        ctx.moveIndex = cast.moveIndex >= 0 ? cast.moveIndex : -1;
        ctx.chargeFraction = cast.chargeFraction;
        ctx.chargeLevel = cast.chargeLevel;
        ctx.fromTrigger = cast.fromTrigger;
        ctx.restored = cast.isRestored();
        ctx.pressOrdinal = cast.pressOrdinal;
        if (cast.self != null && cast.self.isValid()) ctx.self = cast.self;
        else if (caster != owner) ctx.self = owner;
        ctx.cast = cast;
        ctx.reseedRng(tick);
        return ctx;
    }
}
