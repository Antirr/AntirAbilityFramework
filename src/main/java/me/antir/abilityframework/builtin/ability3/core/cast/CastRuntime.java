package me.antir.abilityframework.builtin.ability3.core.cast;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.api.AbilityApi;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.core.action.state.CostAction;
import me.antir.abilityframework.builtin.ability3.core.dispatch.ComboHints;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.Segment;
import me.antir.abilityframework.builtin.ability3.core.program.Segments;
import me.antir.abilityframework.builtin.ability3.core.runner.RunnerOps;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContextPool;
import me.antir.abilityframework.builtin.ability3.data.CastResult;

/**
 * THE cast machine (cast-lifecycle-refactor step 4) — what {@code TimelineDriver} was, with its
 * three-case switch over an untyped {@code driverState} replaced by one walk over the move's
 * compiled {@link Segment} plan.
 *
 * <p>The whole state machine is four rules:
 * <ul>
 *   <li><b>arm</b> — resolve the segment's duration; zero-length is SKIPPED (except a held
 *       Duration-0 channel, which is endless), then run its {@code OnStart}.</li>
 *   <li><b>end, either way</b> — run the segment's {@code OnEnd}.</li>
 *   <li><b>complete only</b> — advance to the next segment; none left means the cast is done.</li>
 *   <li><b>pulse</b> — a channel segment only; a body that aborts ends the segment.</li>
 * </ul>
 * Windups and recoveries still vanish silently on an interrupt because they carry no
 * {@code OnEnd}, not because a case says so.
 *
 * <p>Anything a KIND does beyond those four rules lives behind {@link SegmentBehavior}, looked up
 * from {@link SegmentBehaviors}. That is what the {@code isCharge()} branches became: charging had
 * grown a case in four of the five methods here — a clock on arm, a body that replaced the channel
 * pulse, a minimum to test on complete, a readout to close on both terminal paths — and every
 * future kind would have cost four more. The rules below are now genuinely kind-agnostic.
 */
public final class CastRuntime
{
    private CastRuntime() {}

    // ==================== activation ====================

    /**
     * Walks a fresh cast's plan from the top: runs the payload inline when nothing ahead of it
     * suspends, and otherwise acquires the lane and arms the first suspending segment.
     *
     * <p>The lane is taken at the moment of the first ARM, which is what unified the two orders
     * the activator used to have (lane-then-windup, but payload-then-recovery).
     *
     * @return the installed cast, or null when the move never suspended (a one-shot: nothing was
     * allocated and no lane was touched) or the lane rejected it. The caller pools {@code cast}.
     */
    public static Cast begin(AbilityContext ctx, AbilityProgram program, AbilityProgram.Move move, Cast cast, boolean held)
    {
        Segments.Step step = new Segments.Step();
        Segments.walk(move.segments, 0, held, resolver(ctx), step);
        if (step.ranPayload) runPayload(ctx, program, move);
        if (step.armIndex < 0) return null;
        if (CastOps.tryStart(ctx.store, ctx.commandBuffer, ctx.caster, cast, move.lanePolicy) != RunnerOps.START_OK) return null;
        arm(ctx.store, ctx.commandBuffer, ctx.caster, cast, step.armIndex, step.lengthTicks, ctx.tick());
        return cast;
    }

    /**
     * Installs a cast that starts ALREADY RUNNING at segment 0 — the side-channel shape, which
     * the refactor's own note calls "a cast that starts already running". A {@code Channel} or
     * {@code Windup} action carries its own one-segment plan and arrives here instead of walking
     * a move timeline.
     *
     * @param owner       the entity the cast is installed on (a stance is always the caster's)
     * @param overrideTicks -1 to resolve the length from the plan; otherwise an explicit
     *                      remainder, with 0 meaning endless (a restored finite channel)
     * @return whether the install took the lane and armed
     */
    public static boolean beginRunning(AbilityContext ctx, Ref<EntityStore> owner, Cast cast, byte lanePolicy, int overrideTicks)
    {
        Segment[] plan = cast.plan();
        if (plan.length == 0) return false;
        if (CastOps.tryStart(ctx.store, ctx.commandBuffer, owner, cast, lanePolicy) != RunnerOps.START_OK) return false;
        if (cast.source != null) cast.source.onCastStarted(ctx, owner, cast);
        int ticks = overrideTicks >= 0 ? overrideTicks : resolver(ctx).ticksFor(plan[0]);
        arm(ctx.store, ctx.commandBuffer, owner, cast, 0, ticks, ctx.tick());
        return true;
    }

    // ==================== wakes ====================

    /**
     * The current segment finished normally. Runs its {@code OnEnd}, then advances — running the
     * payload if the walk crosses it and arming the next suspending segment.
     *
     * @return true when the cast is DONE (remove, cascade, pool); false when it advanced in place
     * and stays live, keeping its lane.
     */
    public static boolean complete(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                   Ref<EntityStore> owner, Cast cast)
    {
        Segment[] plan = cast.plan();
        if (plan.length == 0) return true;
        long tick = store.getExternalData().getWorld().getTick();

        if (cast.source != null) cast.source.onCastEnding(store, commandBuffer, owner, cast, true);
        Segment ending = cast.segment();
        if (ending != null)
        {
            SegmentBehavior behavior = SegmentBehaviors.of(ending);
            byte verdict = behavior.onComplete(store, commandBuffer, owner, cast, ending, tick);
            behavior.onEnd(store, commandBuffer, owner, cast, ending, true);
            // The kind refused on its own terms (a hold released under its minimum): the cast fails
            // here rather than advancing. Nothing was committed, so this is simply where it stops.
            if (verdict == SegmentBehavior.ABORT)
            {
                runFail(store, commandBuffer, owner, cast);
                return true;
            }
            runList(store, commandBuffer, owner, cast, ending.onEnd);
            runList(store, commandBuffer, owner, cast, ending.onComplete);
        }

        AbilityContext ctx = CastOps.beginWakeContext(store, commandBuffer, owner, cast, tick);
        AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
        Segments.Step step = new Segments.Step();
        try
        {
            Segments.walk(plan, cast.segmentIndex + 1, cast.isHeld(), resolver(ctx), step);
        }
        finally
        {
            pool.release(ctx);
        }

        AbilityProgram.Move move = cast.move();
        if (step.ranPayload && move != null) runPayloadWake(store, commandBuffer, owner, cast, move, tick);
        if (step.armIndex < 0) return true;
        arm(store, commandBuffer, owner, cast, step.armIndex, step.lengthTicks, tick);
        return false;
    }

    /**
     * Hard stop. The current segment's {@code OnEnd} still runs — a channel clears its control
     * flags and drops its sustained effects — and nothing else does: no {@code OnComplete}, no
     * advance, so no payload.
     */
    public static void interrupt(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                 Ref<EntityStore> owner, Cast cast)
    {
        if (cast.source != null) cast.source.onCastEnding(store, commandBuffer, owner, cast, false);
        Segment segment = cast.segment();
        if (segment == null) return;
        // A broken hold takes its readout with it, and commits nothing — no cooldown, no costs.
        SegmentBehaviors.of(segment).onEnd(store, commandBuffer, owner, cast, segment, false);
        runList(store, commandBuffer, owner, cast, segment.onEnd);
    }

    /**
     * Runs the move's {@code OnFail}. The seam a charge released under its minimum needs: the press
     * is over, nothing committed, and the author's "you did not hold it long enough" feedback is
     * the only thing left to run.
     */
    private static void runFail(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                Ref<EntityStore> owner, Cast cast)
    {
        AbilityProgram.Move move = cast.move();
        if (move == null || move.onFail.isEmpty()) return;
        long tick = store.getExternalData().getWorld().getTick();
        AbilityContext ctx = CastOps.beginWakeContext(store, commandBuffer, owner, cast, tick);
        AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
        try
        {
            move.onFail.run(ctx);
        }
        finally
        {
            pool.release(ctx);
        }
    }

    /**
     * One channel pulse. A body that ABORTS — a {@code Cost} it cannot pay, a guard that no
     * longer holds — COMPLETES the segment, which is what replaced the {@code Upkeep} key.
     */
    public static void pulse(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                             Ref<EntityStore> owner, Cast cast)
    {
        Segment segment = cast.segment();
        if (segment == null) return;
        long tick = store.getExternalData().getWorld().getTick();
        // A kind that owns its pulse (the hold) handles it and stops here.
        if (!SegmentBehaviors.of(segment).onPulse(store, commandBuffer, owner, cast, segment, tick)) return;
        if (!segment.isChannel()) return;
        // Keeps a persistent finite channel's countdown honest without a ledger write: a stance
        // saved with 12 seconds left comes back with 12, and a hard kill loses at most one pulse.
        cast.refreshSavedRemaining(tick);
        if (segment.onTick.isEmpty()) return;
        AbilityContext ctx = CastOps.beginWakeContext(store, commandBuffer, owner, cast, tick);
        AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
        try
        {
            segment.onTick.run(ctx);
            if (ctx.result != CastResult.OK) cast.endTick = tick;
        }
        finally
        {
            pool.release(ctx);
        }
    }

    // ==================== the payload ====================

    /**
     * The payload: the move's {@code OnExecute} (its {@code OnStart} gate already ran at
     * activation), plus the slot's current state Execute for the synthetic main move of a
     * stateful ability, plus the combo next-hint write.
     *
     * <p>Shared by the inline activation path (targets seeded from the door) and the wake path
     * (targets re-seeded from the cast's capture record).
     */
    public static void runPayload(AbilityContext ctx, AbilityProgram program, AbilityProgram.Move move)
    {
        // The SPLIT costs (gate Cost actions with When: OnExecute) are taken HERE, re-checked
        // atomically: a hold long enough to charge a chant is long enough for the caster to have
        // spent that resource elsewhere, and this is the moment the cast actually commits.
        if (move.deferredCosts.length > 0 && !CostAction.pay(ctx, move.deferredCosts, true)) return;
        move.execute.run(ctx);
        if (move.runStateExecute && ctx.slot >= 0)
        {
            AbilityProgram.State state = program.state(
                AbilityBooks.state(ctx.store, ctx.caster, program.id, program.defaultStateName));
            // The state's own gate runs HERE rather than at activation: a state body is an
            // addition to the cast in flight, not a second door onto it.
            if (state != null)
            {
                state.onStart.run(ctx);
                if (ctx.result == CastResult.OK) state.execute.run(ctx);
            }
        }
        if (move.nextMoveIndex >= 0) ComboHints.write(ctx, program, move);
    }

    private static void runPayloadWake(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                       Ref<EntityStore> owner, Cast cast, AbilityProgram.Move move, long tick)
    {
        AbilityContext ctx = CastOps.beginWakeContext(store, commandBuffer, owner, cast, tick);
        AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
        try
        {
            ctx.clearTargets();
            if (cast.seededTarget != null && cast.seededTarget.isValid()) ctx.addTarget(cast.seededTarget, null);
            runPayload(ctx, cast.program, move);
        }
        finally
        {
            pool.release(ctx);
        }
    }

    // ==================== arming ====================

    /**
     * Arms segment {@code index}: schedule first, then its {@code OnStart}.
     *
     * <p>That order is deliberate and differs from the old {@code enterChannel}, which ran
     * {@code OnStart} before writing the deadline and so silently swallowed an {@code EndCast}
     * inside it. Here the opening body can end the segment it just opened.
     */
    private static void arm(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                            Ref<EntityStore> owner, Cast cast, int index, int ticks, long tick)
    {
        Segment[] plan = cast.plan();
        if (index < 0 || index >= plan.length) return;
        Segment segment = plan[index];
        cast.segmentIndex = index;
        cast.endTick = ticks > 0 ? tick + ticks : Long.MAX_VALUE;
        setInterruptible(cast, segment.interruptible);

        AbilityContext ctx = CastOps.beginWakeContext(store, commandBuffer, owner, cast, tick);
        AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
        try
        {
            SegmentBehavior behavior = SegmentBehaviors.of(segment);
            if ((segment.isChannel() || behavior.pulsesEveryTick()) && segment.interval != null)
            {
                // A hold's interval resolves to 0 and clamps to 1 — it is watched every tick.
                cast.pulseTicks = Math.max(1, ctx.secondsToTicks(ctx.scaled(segment.interval)));
                cast.nextPulseTick = tick + cast.pulseTicks;
            }
            else
            {
                cast.pulseTicks = 0;
                cast.nextPulseTick = Long.MAX_VALUE;
            }
            behavior.onArm(store, commandBuffer, owner, cast, segment, tick);
            if (!segment.onStart.isEmpty()) segment.onStart.run(ctx);
        }
        finally
        {
            pool.release(ctx);
        }
    }

    /** Runs a segment lifecycle list inside a fresh cast-wake context. */
    private static void runList(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                Ref<EntityStore> owner, Cast cast, ActionList list)
    {
        if (list == null || list.isEmpty()) return;
        long tick = store.getExternalData().getWorld().getTick();
        AbilityContext ctx = CastOps.beginWakeContext(store, commandBuffer, owner, cast, tick);
        AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
        try
        {
            list.run(ctx);
        }
        finally
        {
            pool.release(ctx);
        }
    }

    /**
     * Resolves a segment's declared duration for one live cast. Read through {@code ctx.scaled}
     * so a Calculator/expression form evaluates against live caster state — which the old wake
     * path did NOT do (it read {@code .get(level)} while the activation path used {@code scaled}),
     * so a calculator-form Duration could disagree with itself between press and wake.
     */
    private static Segments.TickResolver resolver(AbilityContext ctx)
    {
        return segment ->
        {
            if (segment.duration == null) return 0;
            float seconds = ctx.scaled(segment.duration);
            if (seconds <= 0.0f) return 0;
            if (segment.castSpeedScaled && ctx.caster != null && ctx.caster.isValid())
                seconds /= AbilityApi.castSpeedFactor(ctx.store, ctx.caster);
            return ctx.secondsToTicks(seconds);
        };
    }

    public static void setInterruptible(Cast cast, boolean interruptible)
    {
        if (interruptible) cast.flags |= Cast.FLAG_INTERRUPTIBLE;
        else cast.flags &= ~Cast.FLAG_INTERRUPTIBLE;
    }
}
