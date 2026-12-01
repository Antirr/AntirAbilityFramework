package me.antir.abilityframework.builtin.ability3.core.runner;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.runtime.Runners;
import me.antir.abilityframework.builtin.ability3.core.cast.CastOps;
import me.antir.abilityframework.builtin.ability3.core.cast.LaneOps;
import me.antir.abilityframework.builtin.ability3.debug.CastTrace;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContextPool;
import me.antir.abilityframework.builtin.ability3.api.events.runner.RunnerStopEvent;

/**
 * Start/stop plumbing and THE lane algebra (moves-runners-dispatch design 5.2). All
 * checks iterate the entity's live runners (typically 1–4) at START time only —
 * press-frequency work, never tick-frequency. No global bitmask, no lane-count cap.
 */
public final class RunnerOps
{
    // ---- end reasons ----
    /** Normal end: cleanup AND continuation run (a channel's Execute payload fires). */
    public static final byte END_COMPLETE = 0;
    /** Hard stop: cleanup only (a channel's OnEnd), the continuation is skipped. */
    public static final byte END_INTERRUPT = 1;
    /** Silent drop: no driver callbacks at all (EndCast Complete:false heritage). */
    public static final byte END_ABANDON = 2;

    // ---- tryStart results ----
    public static final byte START_OK = 0;
    public static final byte START_REJECTED = 1;
    // There is no START_QUEUED: buffering used to be a verdict the lane algebra could return, from
    // a LaneMatrix cell nothing ever set. It is now a property of the incoming PRESS — the move's
    // own Buffer window — so the algebra answers only "may I start", which is all a lane means.

    // ---- own-lane occupancy policies (design 5.1.3) ----
    public static final byte POLICY_REJECT = 0;
    public static final byte POLICY_REPLACE = 1;

    private RunnerOps() {}

    /**
     * The READ-ONLY lane algebra (design 5.2), also usable as a precheck dry-run, and now the
     * whole of it: a lane means EXCLUSION and nothing else, so the only question is whether the
     * incoming lane is already occupied, answered by the own-lane policy. Cross-lane verdicts —
     * the {@code LaneMatrix}, whose only two cells were the restraint case — are gone; restraint
     * is a sourced AbilityLocks grant the restraining ability installs, which the wheel and the AI
     * can SEE. Nothing is stopped or added here.
     */
    public static byte check(Runners comp, int lane, int band, byte ownLanePolicy)
    {
        return LaneOps.check(null, comp, lane, band, ownLanePolicy);
    }

    /**
     * The lane algebra with effects, evaluated once per suspending start: on an OK verdict the
     * incumbents an own-lane Replace displaces are interrupted — in BOTH containers, since a
     * lane excludes across the whole entity — and the runner is added to the owner's
     * {@link Runners} (component created/pending-attached as needed).
     */
    public static byte tryStart(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                Ref<EntityStore> owner, Runner incoming, byte ownLanePolicy)
    {
        RunnerService service = store.getResource(RunnerService.getResourceType());
        long tick = store.getExternalData().getWorld().getTick();
        if (incoming.lane != Lanes.NONE)
        {
            byte verdict = LaneOps.check(store, commandBuffer, owner, incoming.lane, incoming.band, ownLanePolicy);
            if (verdict != START_OK) return verdict;
            LaneOps.evict(store, commandBuffer, owner, incoming.lane);
        }
        Runners comp = service.runnersFor(commandBuffer, owner, tick, true);
        incoming.startTick = tick;
        comp.add(incoming);
        if (CastTrace.active())
            CastTrace.log(commandBuffer, owner,
                "runner start " + CastTrace.label(incoming)
                    + (incoming.endTick == Long.MAX_VALUE ? " (until stopped)" : ""));
        return START_OK;
    }

    /** Adds a no-lane runner (holders, foreign installs) — the algebra never applies. */
    public static void startBeside(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                   Ref<EntityStore> owner, Runner runner)
    {
        RunnerService service = store.getResource(RunnerService.getResourceType());
        long tick = store.getExternalData().getWorld().getTick();
        runner.startTick = tick;
        service.runnersFor(commandBuffer, owner, tick, true).add(runner);
    }

    /**
     * Ends a runner. While the driver callback runs the runner is flagged ENDING (the
     * occupancy queries treat it as gone, so continuations start on the logically-freed
     * lane). A {@code complete} that returns false TRANSITIONED the runner in place
     * (windup → channel → recovery) — it stays live, keeping its lane. A terminal end
     * removes it, enqueues the cross-entity cascade, returns it to the pool, and queues
     * a GUARDED component removal (re-checked at command-execution time, so a same-tick
     * re-populate is never eaten).
     */
    public static void end(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                           Ref<EntityStore> owner, Runners comp, Runner runner, byte reason)
    {
        if (runner.isEnding()) return;
        String was = CastTrace.active()
            ? CastTrace.label(runner) : null;
        runner.flags |= Runner.FLAG_ENDING;
        boolean done = true;
        try
        {
            if (reason == END_COMPLETE) done = runner.driver.complete(store, commandBuffer, owner, runner);
            else if (reason == END_INTERRUPT) runner.driver.interrupt(store, commandBuffer, owner, runner);
        }
        finally
        {
            if (!done)
            {
                runner.flags &= ~Runner.FLAG_ENDING; // transitioned in place — still live
                if (was != null)
                    CastTrace.log(commandBuffer, owner,
                        "runner " + was + " -> " + CastTrace.label(runner));
            }
            else
            {
                if (was != null)
                    CastTrace.log(commandBuffer, owner, "runner end " + was + " ("
                        + (reason == END_COMPLETE ? "complete" : reason == END_INTERRUPT ? "interrupt" : "abandon")
                        + (runner.depCount > 0 ? ", cascading " + runner.depCount + " dependent(s)" : "") + ")");
                comp.remove(runner);
                // Cascade on every terminal end path (design 7): a completing parent
                // completes its dependents (Held's OnEnd cleanup runs); an interrupted or
                // abandoned one interrupts them — never a silent drop.
                for (int i = 0; i < runner.depCount; i++)
                {
                    Ref<EntityStore> dependent = runner.depEntity[i];
                    if (dependent != null && dependent.isValid())
                        commandBuffer.invoke(dependent, new RunnerStopEvent(runner.depRunner[i],
                            reason == END_COMPLETE ? END_COMPLETE : END_INTERRUPT));
                }
                store.getResource(RunnerService.getResourceType()).release(runner);
                // The blocking entry's end fires the buffered press (design 5.3), whichever
                // container it lived in — the buffer itself moved to CastState.
                CastOps.fireQueuedPress(store, commandBuffer, owner);
                maybeQueueRemoval(commandBuffer, owner, comp);
            }
        }
    }

    /** Ends the live runner with this id, if any (stale ids fizzle — the backstop). */
    public static void endById(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                               Ref<EntityStore> owner, int runnerId, byte reason)
    {
        Runners comp = commandBuffer.getComponent(owner, Runners.getComponentType());
        if (comp == null) return;
        Runner runner = comp.byId(runnerId);
        if (runner != null) end(store, commandBuffer, owner, comp, runner, reason);
    }

    /** Ends every live runner (owner despawn sweep — cascades still fire). */
    public static void endAll(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                              Ref<EntityStore> owner, Runners comp, byte reason)
    {
        for (int i = comp.count() - 1; i >= 0; i--)
            end(store, commandBuffer, owner, comp, comp.at(i), reason);
    }

    /**
     * Queues removal of an empty Runners component. The removal RE-CHECKS emptiness when
     * the command executes (commands run FIFO over the live store), so a runner started
     * between queue and consume keeps the component alive — no lost-add race.
     */
    public static void maybeQueueRemoval(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> owner, Runners comp)
    {
        if (!comp.isEmpty()) return;
        commandBuffer.run(store ->
        {
            if (!owner.isValid()) return;
            Runners live = store.getComponent(owner, Runners.getComponentType());
            if (live != null && live.isEmpty()) store.removeComponentIfExists(owner, Runners.getComponentType());
        });
    }

    /**
     * A pooled context wired for a runner wake: attribution/level/charge crossed the
     * suspension via the runner's capture fields; the RNG re-derives from (castId, wake
     * tick) so pulse N and pulse N+1 roll independently (the ConstructActions lesson).
     * Callers release to the pool in a finally block.
     */
    public static AbilityContext beginWakeContext(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                                  Ref<EntityStore> owner, Runner runner, long tick)
    {
        AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
        AbilityContext ctx = pool.acquire();
        Ref<EntityStore> caster = runner.caster != null && runner.caster.isValid() ? runner.caster : owner;
        ctx.begin(store, commandBuffer, caster, runner.program, runner.level, runner.castId);
        ctx.slot = runner.slot;
        ctx.chargeFraction = runner.chargeFraction;
        ctx.chargeLevel = runner.chargeLevel;
        ctx.fromTrigger = runner.fromTrigger;
        // Every list this runner wakes — OnStart on a rebuild, and OnTick/OnEnd thereafter —
        // can tell it was restored rather than pressed. See the Restored guard.
        ctx.restored = runner.isRestored();
        ctx.pressOrdinal = runner.pressOrdinal;
        if (runner.self != null && runner.self.isValid()) ctx.self = runner.self;
        else if (caster != owner) ctx.self = owner;
        ctx.runner = runner;
        ctx.reseedRng(tick);
        return ctx;
    }

    private static boolean contains(int[] lanes, int lane)
    {
        for (int candidate : lanes)
            if (candidate == lane) return true;
        return false;
    }
}
