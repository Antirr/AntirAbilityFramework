package me.antir.abilityframework.builtin.ability3.core;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.GameMode;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.core.dispatch.Variants;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContextPool;
import me.antir.abilityframework.builtin.ability3.data.CastResult;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.debug.CastTrace;
import me.antir.abilityframework.builtin.ability3.data.FailReason;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityCastEvent;
import me.antir.abilityframework.builtin.ability3.api.cast.CastAttempt;
import me.antir.abilityframework.builtin.ability3.api.cast.CastDispatch;
import me.antir.abilityframework.builtin.ability3.api.cast.CastPhase;
import me.antir.abilityframework.builtin.ability3.core.dispatch.ComboHints;
import me.antir.abilityframework.builtin.ability3.core.dispatch.SlotRegistry;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.cast.Cast;
import me.antir.abilityframework.builtin.ability3.core.cast.CastOps;
import me.antir.abilityframework.builtin.ability3.core.cast.CastQueries;
import me.antir.abilityframework.builtin.ability3.core.cast.CastRuntime;
import me.antir.abilityframework.builtin.ability3.core.cast.ChargeRuntime;
import me.antir.abilityframework.builtin.ability3.core.cast.LaneOps;
import me.antir.abilityframework.builtin.ability3.core.runner.RunnerOps;
import me.antir.abilityframework.builtin.ability3.core.runner.RunnerService;
import com.hypixel.hytale.component.ComponentAccessor;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.component.ResolvedSlots;
import me.antir.abilityframework.builtin.ability3.component.runtime.CastState;
import me.antir.abilityframework.builtin.ability3.core.triggers.EventTrigger;
import me.antir.abilityframework.builtin.ability3.core.triggers.TriggerFamily;

/**
 * THE activation funnel (one core, many doors) on the runner model
 * (moves-runners-dispatch design). Every door — manual cast, event trigger, hold press,
 * move-bar dispatch — runs the same validation (enabled, lanes, cooldown/charges) and
 * then the program's GATE — its leading self-guarding actions (IAbilityCost checks, guards),
 * which abort via {@code ctx.result} BEFORE anything commits (action-only gate design:
 * there is no separate condition pre-pass) — then starts the same move TIMELINE:
 * windup → channel → payload → recovery, held by one lane runner. One-shots (no
 * windup/channel/recovery) run inline and never allocate a runner or occupy a lane —
 * pressing an instant ability beside a running channel simply works, which is what the
 * old channel Fork hack approximated.
 *
 * <p>Legacy BUSY is now "the move's lane would reject" (design 5): a suspending cast
 * contends through the lane algebra, everything else runs beside.
 */
public final class AbilityActivator
{
    public enum Door
    {
        MANUAL,
        TRIGGER,
        HELD,
        /**
         * World-sourced cast (trigger volumes, future zone/scripting doors): full funnel like
         * MANUAL but with no held-input charging and no queue buffering (a zone replaying a
         * press later would surprise) — and unlike TRIGGER it still announces AbilityCastEvent.
         */
        WORLD
    }

    private AbilityActivator() {}

    /** The world's cast-handler dispatcher — the per-world half of the {@code CastHandler} seam. */
    private static CastDispatch castDispatch(Store<EntityStore> store) {
        return store.getResource(CastDispatch.getResourceType());
    }

    /** Creative-mode players skip cooldown gating and never spend charges. */
    private static boolean isCreative(Store<EntityStore> store, Ref<EntityStore> caster)
    {
        Player player = store.getComponent(caster, Player.getComponentType());
        return player != null && player.getGameMode() == GameMode.Creative;
    }

    // ==================== ability-level gate (timeline casts) ====================
    /**
     * The read-only half of the gate: everything {@link #activate} would reject EXCEPT
     * charge-time input (NOT_CHARGED needs the released seconds). Nothing is spent and
     * no runner starts, so interactions call this at charge START — a player should
     * never be able to wind up an ability they cannot use.
     */
    public static CastResult precheck(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                      Ref<EntityStore> caster, String abilityId, Door door)
    {
        return precheck(store, commandBuffer, caster, abilityId, door, false);
    }

    /**
     * Forced variant ({@code forced == true}): an item-bound cast skips the learned/unlock
     * gate — NOT_LEARNED, the {@code isCastable} bits and policy suppression are bypassed,
     * so a weapon's ability fires regardless of the caster's book. Everything universal
     * still applies (lanes and — when a slot exists — cooldown; the program's own gate
     * actions run at activation).
     */
    public static CastResult precheck(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                      Ref<EntityStore> caster, String abilityId, Door door, boolean forced)
    {
        return precheck(store, commandBuffer, caster, AbilityDefinitions.programFor(store, caster, abilityId),
            abilityId, door, forced, null);
    }

    /**
     * @param resolved out-cell for the program the PRECHECK walk settled on (see
     *                 {@link CastAttempt#useProgram}); null when the caller does not care, which is
     *                 every read-only probe — nothing downstream of them casts.
     */
    private static CastResult precheck(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                                       AbilityProgram program, String abilityId, Door door, boolean forced,
                                       AbilityProgram[] resolved)
    {
        if (program == null) return CastResult.UNKNOWN_ABILITY;
        if ((door == Door.MANUAL || door == Door.WORLD) && program.passive) return CastResult.PASSIVE;

        int slot = AbilityBooks.slotOf(store, caster, abilityId);
        if (!forced)
        {
            if (slot < 0) return CastResult.NOT_LEARNED;
            if (!AbilityBooks.isCastable(store, caster, abilityId, program)) return CastResult.DISABLED;
        }
        int level = slot >= 0 ? AbilityBooks.level(store, caster, abilityId, program) : 1;
        // Lanes are read off the INCOMING program, ahead of the walk: the gate needs a move to test
        // and the walk needs a program to hand the handlers, so one of the two has to go first. A
        // busy lane therefore still beats a handler veto, which is the precedence this always had.
        CastResult laneGate = checkLanes(store, commandBuffer, caster, program.timeline[0], level, door);
        if (laneGate != CastResult.OK) return laneGate;

        // PRECHECK handlers (step 9): the framework's own modifier-variant resolution first, then
        // host-mod work — a vow that seals an ability, a domain policy, a sentence. Run here, inside
        // the read-only half, so a veto is visible to the wheel and the AI advisor rather than only
        // surfacing when the player presses into it.
        CastAttempt walked = castDispatch(store).run(CastPhase.PRECHECK, store, commandBuffer, caster, null,
            program, program.timeline[0], 0L);
        if (walked != null)
        {
            if (walked.isFailed()) return walked.result();
            // Read the substitution back WHILE THE ATTEMPT IS STILL BOUND — it is reused by the next
            // walk. Everything below (state, cooldown, charges) is a property of the program that
            // will actually run, so it has to be asked of the resolved one.
            program = walked.program();
            if (resolved != null) resolved[0] = program;
            if (slot >= 0) level = AbilityBooks.level(store, caster, abilityId, program);
        }

        World world = store.getExternalData().getWorld();
        long tick = world.getTick();

        AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
        AbilityContext ctx = pool.acquire();
        ctx.begin(store, commandBuffer, caster, program, level, 0L);
        ctx.slot = slot;
        try
        {
            // Cooldown/charges live on the book slot — a forced, unlearned cast has none, so it
            // skips this entirely (its rate limit is the interaction's RequireNewClick). When a
            // slot exists they may be overridden by its current state (else top-level). Read
            // through ctx so a Calculator-form Cooldown.Seconds resolves against live caster state.
            if (slot >= 0)
            {
                AbilityProgram.State state = currentState(store, caster, program, abilityId);
                ScaledFloat cdScaled = state != null && state.cooldownSeconds != null ? state.cooldownSeconds : program.cooldownSeconds;
                int maxCharges = state != null && state.maxCharges >= 0 ? AbilityProgram.chargesAt(state.maxChargesScaled, state.maxCharges, level) : AbilityProgram.chargesAt(program.maxChargesScaled, program.maxCharges, level);
                boolean persistent = state != null && state.cooldownPersistent != null ? state.cooldownPersistent : program.cooldownPersistent;
                int cooldownTicks = Math.max(0, Math.round(ctx.scaled(cdScaled) * world.getTps()));
                AbilityBooks.restoreAfterLoad(store, caster, abilityId, persistent, tick, world.getTps());
                AbilityBooks.refillCharges(store, caster, abilityId, tick, cooldownTicks, world.getTps());
                if ((!AbilityBooks.hasCharge(store, caster, abilityId, maxCharges)
                    || AbilityBooks.spendGateClosed(store, caster, abilityId, tick)) && !isCreative(store, caster)) return CastResult.ON_COOLDOWN;
            }

            // No cost/condition pre-pass: the program's leading gate actions run at
            // activation (action-only gate design) — running the ability IS the check.
            return CastResult.OK;
        }
        finally
        {
            pool.release(ctx);
        }
    }

    /**
     * The lane gate raw verdict (design 5.2, read-only): only a cast that would SUSPEND
     * contends — one-shots occupy no lane and run beside anything.
     */
    private static byte laneVerdict(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                    Ref<EntityStore> caster, AbilityProgram.Move move, int level, Door door)
    {
        if (!move.suspends(level) && door != Door.HELD) return RunnerOps.START_OK;
        return LaneOps.check(store, commandBuffer, caster, move.lane, move.band, move.lanePolicy);
    }

    /**
     * Precheck-shaped lane gate: QUEUE reads as OK here so a queueable press may wind up
     * — the activation path buffers it (design 5.3); only a hard reject is BUSY.
     */
    private static CastResult checkLanes(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                         Ref<EntityStore> caster, AbilityProgram.Move move, int level, Door door)
    {
        return laneVerdict(store, commandBuffer, caster, move, level, door) == RunnerOps.START_REJECTED
            ? CastResult.BUSY : CastResult.OK;
    }

    /**
     * Buffers a lane-rejected press on the caster (design 5.3, step 7): one slot, last press wins,
     * fired when the blocking entry ends, dropped after the move's own window.
     *
     * <p>Opt-in and per-move: a move that authors no {@code Buffer} drops the press, which is what
     * everything did before the key existed. Only MANUAL presses buffer — a held press cannot
     * meaningfully replay through the manual door, and a trigger retrying later would surprise.
     *
     * @return QUEUED when the press was held, or BUSY when it was not
     */
    private static CastResult bufferPress(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                                          AbilityProgram.Move move, int level, Door door,
                                          String abilityId, int moveRef, int pressOrdinal, float chargeSeconds, boolean forced)
    {
        if (door != Door.MANUAL || move == null || move.bufferSeconds == null) return CastResult.BUSY;
        float seconds = move.bufferSeconds.get(level);
        if (seconds <= 0.0f) return CastResult.BUSY;

        World world = store.getExternalData().getWorld();
        CastState comp = store.getResource(RunnerService.getResourceType())
            .castsFor(commandBuffer, caster, world.getTick(), true);
        if (comp == null) return CastResult.BUSY;
        comp.queuePress(abilityId, moveRef, pressOrdinal, chargeSeconds, forced,
            world.getTick() + Math.max(1, Math.round(seconds * world.getTps())));
        if (CastTrace.active())
            CastTrace.log(commandBuffer, caster,
                "press buffered: " + abilityId + (moveRef >= 0 ? "#" + moveRef : "")
                    + String.format(" (fires when the blocker ends, %.1fs window)", seconds));
        return CastResult.QUEUED;
    }

    // ======================== FAILURE REPORTING ========================
    /**
     * Classifies a funnel verdict. Gate rejections carry no per-action detail — the verdict IS
     * the cause — so this is a pure mapping.
     */
    private static FailReason reasonFor(CastResult result)
    {
        return switch (result)
        {
            case UNKNOWN_ABILITY -> FailReason.UNKNOWN_ABILITY;
            case NOT_LEARNED -> FailReason.NOT_LEARNED;
            case PASSIVE -> FailReason.PASSIVE;
            case DISABLED -> FailReason.DISABLED;
            case LOCKED -> FailReason.LOCKED;
            case BUSY -> FailReason.LANE_BUSY;
            case ON_COOLDOWN -> FailReason.COOLDOWN;
            case NOT_CHARGED -> FailReason.UNDERCHARGED;
            case CANT_AFFORD -> FailReason.COST;
            case CONDITION_FAILED, FAILED -> FailReason.GUARD;
            default -> FailReason.UNSPECIFIED;
        };
    }

    /**
     * Announces a cast that did not happen. Every rejection path funnels through here so a
     * feedback surface subscribes ONCE instead of inferring failure from a returned enum it
     * never sees (the interaction layer discards it).
     *
     * <p>QUEUED and OK are not failures and never reach this.
     */
    private static void fizzle(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster, AbilityProgram program,
                               String abilityId, int moveIndex, CastResult result, FailReason reason, String detail, Throwable cause)
    {
        commandBuffer.invoke(caster, new AbilityCastEvent(program, abilityId, moveIndex, result, reason, detail, cause));
    }

    /** Gate-rejection form: the verdict classifies itself. */
    private static void fizzle(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                               AbilityProgram program, String abilityId, int moveIndex, CastResult result)
    {
        fizzle(commandBuffer, caster, program, abilityId, moveIndex, result, reasonFor(result), null, null);
    }

    /**
     * Runs a move's authored {@code OnFail} on a fresh context, guarded against re-entering
     * itself (step 8): a handler that casts, whose cast fails, would otherwise call this again.
     *
     * <p>Every rejection reaches this now, not just the ones that got as far as the move's own
     * program. A cooldown or lane rejection used to return before a move was even selected, so
     * the handler an author wrote for "this press did nothing" was silent for exactly the cases a
     * player most often hits.
     *
     * @return whether a handler actually ran — the caller can then drop its generic feedback line
     */
    private static boolean runFail(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                                   AbilityProgram program, AbilityProgram.Move move, CastResult result)
    {
        if (program == null || move == null || move.onFail.isEmpty()) return false;
        AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
        int slot = AbilityBooks.slotOf(store, caster, program.id);
        int level = slot >= 0 ? AbilityBooks.level(store, caster, program.id, program) : 1;
        long castId = pool.nextCastId();
        if (!pool.enterFailureHandler(castId)) return false;
        AbilityContext ctx = pool.acquire();
        ctx.begin(store, commandBuffer, caster, program, level, castId);
        ctx.slot = slot;
        ctx.moveIndex = move.index;
        try
        {
            move.onFail.run(ctx);
        }
        finally
        {
            pool.release(ctx);
            pool.exitFailureHandler(castId);
        }
        return true;
    }

    /** {@link #runFail} on a context that is already in hand (the in-cast failure paths). */
    private static void runFail(AbilityContext ctx, AbilityProgram.Move move)
    {
        if (move == null || move.onFail.isEmpty()) return;
        AbilityContextPool pool = ctx.store.getResource(AbilityContextPool.getResourceType());
        if (!pool.enterFailureHandler(ctx.castId)) return;
        try
        {
            move.onFail.run(ctx);
        }
        finally
        {
            pool.exitFailureHandler(ctx.castId);
        }
    }

    /**
     * Payload-failure form: reads the classified cause the failing action recorded on the
     * context. Call BEFORE {@code ctx.clearFailure()} — the downgrade wipes the reason.
     */
    private static void fizzle(AbilityContext ctx, String abilityId, int moveIndex, CastResult result)
    {
        FailReason reason = ctx.failReason != FailReason.NONE ? ctx.failReason : reasonFor(result);
        fizzle(ctx.commandBuffer, ctx.caster, ctx.program, abilityId, moveIndex, result, reason, ctx.failDetail, ctx.failCause);
    }

    public static CastResult activate(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                                      String abilityId, Door door, float chargeSeconds, Ref<EntityStore> seededTarget)
    {
        return activate(store, commandBuffer, caster, abilityId, door, chargeSeconds, seededTarget, false);
    }

    public static CastResult activate(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                                      String abilityId, Door door, float chargeSeconds, Ref<EntityStore> seededTarget, boolean forced)
    {
        return activate(store, commandBuffer, caster, abilityId, door, chargeSeconds, seededTarget, forced, SlotRegistry.NONE);
    }

    /**
     * Activates an ability's TIMELINE (the synthetic main move, or the hint-advanced
     * combo stage for {@code pressOrdinal}). Spends costs/charges, then either runs the
     * payload inline (one-shot) or starts the lane runner (windup/channel/recovery).
     */
    public static CastResult activate(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                                      String abilityId, Door door, float chargeSeconds, Ref<EntityStore> seededTarget,
                                      boolean forced, int pressOrdinal)
    {
        return submit(new CastRequest(store, commandBuffer, caster, abilityId)
            .door(door).charge(chargeSeconds).target(seededTarget).forced(forced).ordinal(pressOrdinal));
    }

    // ======================== THE FUNNEL ========================

    /**
     * The one activation path (one core, many doors). Every kind of cast — an ability timeline, an
     * authored move, a channel fork — walks the same spine:
     *
     * <ol>
     *   <li><b>gate</b> — the kind's read-only precheck, which also settles WHICH program runs
     *       (the modifier variant, plus whatever a host PRECHECK handler substitutes)</li>
     *   <li><b>reject</b> — buffer a busy lane if the move asked to wait, else fizzle + OnFail</li>
     *   <li><b>resolve</b> — which move this request actually casts</li>
     *   <li><b>charge</b> — the held-input window, resolved onto the context</li>
     *   <li><b>commit</b> — the program's own gate actions, then cooldown, then the terminal</li>
     * </ol>
     *
     * <p>{@code activate}, {@code castMove} and {@code activateFork} were this spine written out
     * three times, drifting apart at every step; they are now thin wrappers that build a
     * {@link CastRequest}.
     */
    public static CastResult submit(CastRequest req)
    {
        AbilityProgram program = AbilityDefinitions.programFor(req.store, req.caster, req.abilityId);
        if (program == null) return CastResult.UNKNOWN_ABILITY;

        // The PRECHECK walk decides which program this press actually casts, so the verdict comes
        // back with it — everything below is a property of the program that will really run.
        AbilityProgram[] resolved = {program};
        CastResult gate = gateOf(req, program, resolved);
        if (resolved[0] != null) program = resolved[0];
        if (gate != CastResult.OK) return reject(req, program, gate);

        int slot = AbilityBooks.slotOf(req.store, req.caster, req.abilityId);
        int level = slot >= 0 ? AbilityBooks.level(req.store, req.caster, req.abilityId, program) : 1;

        AbilityProgram.Move move = resolveMoveFor(req, program);
        if (move == null) return CastResult.UNKNOWN_ABILITY;

        if (underMinimumCharge(req, program, move, slot, level)) return CastResult.NOT_CHARGED;
        return commit(req, program, move, slot, level);
    }

    /** The kind's read-only gate — what each old entry point ran before committing anything. */
    private static CastResult gateOf(CastRequest req, AbilityProgram program, AbilityProgram[] resolved)
    {
        return switch (req.kind)
        {
            case MOVE -> precheckMove(req.store, req.commandBuffer, req.caster,
                req.abilityId, req.moveIndex, -1, 1.0f, resolved);
            case FORK -> forkGate(req, program, resolved);
            case ABILITY -> precheck(req.store, req.commandBuffer, req.caster, program,
                req.abilityId, req.door, req.forced, resolved);
        };
    }

    /**
     * The fork's gate. A fork takes no lane and buffers nothing — it runs BESIDE the channel that
     * forked it — so this is only the learned/castable pair, the PRECHECK walk and the slot's
     * charge model. It used to be the one cast path that reached no handler at all.
     */
    private static CastResult forkGate(CastRequest req, AbilityProgram program, AbilityProgram[] resolved)
    {
        int slot = AbilityBooks.slotOf(req.store, req.caster, req.abilityId);
        if (!req.forced)
        {
            if (slot < 0) return CastResult.NOT_LEARNED;
            if (!AbilityBooks.isCastable(req.store, req.caster, req.abilityId, program)) return CastResult.DISABLED;
        }
        CastAttempt walked = castDispatch(req.store).run(CastPhase.PRECHECK, req.store, req.commandBuffer,
            req.caster, null, program, program.timeline[0], 0L);
        if (walked != null)
        {
            if (walked.isFailed()) return walked.result();
            program = walked.program();
            resolved[0] = program;
        }
        if (slot < 0) return CastResult.OK;

        World world = req.store.getExternalData().getWorld();
        long tick = world.getTick();
        int level = AbilityBooks.level(req.store, req.caster, req.abilityId, program);
        AbilityProgram.State state = currentState(req.store, req.caster, program, req.abilityId);
        ScaledFloat cdScaled = state != null && state.cooldownSeconds != null ? state.cooldownSeconds : program.cooldownSeconds;

        AbilityContextPool pool = req.store.getResource(AbilityContextPool.getResourceType());
        AbilityContext ctx = pool.acquire();
        ctx.begin(req.store, req.commandBuffer, req.caster, program, level, 0L);
        ctx.slot = slot;
        try
        {
            int maxCharges = state != null && state.maxCharges >= 0
                ? AbilityProgram.chargesAt(state.maxChargesScaled, state.maxCharges, level)
                : AbilityProgram.chargesAt(program.maxChargesScaled, program.maxCharges, level);
            boolean persistent = state != null && state.cooldownPersistent != null ? state.cooldownPersistent : program.cooldownPersistent;
            int cooldownTicks = Math.max(0, Math.round(ctx.scaled(cdScaled) * world.getTps()));
            AbilityBooks.restoreAfterLoad(req.store, req.caster, req.abilityId, persistent, tick, world.getTps());
            AbilityBooks.refillCharges(req.store, req.caster, req.abilityId, tick, cooldownTicks, world.getTps());
            if ((!AbilityBooks.hasCharge(req.store, req.caster, req.abilityId, maxCharges) || AbilityBooks.spendGateClosed(req.store, req.caster, req.abilityId, tick))
                && !isCreative(req.store, req.caster)) return CastResult.ON_COOLDOWN;
            return CastResult.OK;
        }
        finally
        {
            pool.release(ctx);
        }
    }

    /**
     * Which move this request casts. Deliberately AFTER the gate: {@code ComboHints.resolveStage}
     * advances the chain, and a rejected press must not consume a stage hint.
     */
    private static AbilityProgram.Move resolveMoveFor(CastRequest req, AbilityProgram program)
    {
        switch (req.kind)
        {
            case MOVE:
                if (req.moveIndex < 0 || req.moveIndex >= program.moves.length) return null;
                return program.moves[req.moveIndex];
            case FORK:
                return program.timeline[0];
            default:
                // Combo chains resolve through the pressed slot's next-hint (design 6.3).
                if (program.timeline.length <= 1) return program.timeline[0];
                return ComboHints.resolveStage(req.commandBuffer, req.caster, program, req.pressOrdinal,
                    req.store.getExternalData().getWorld().getTick());
        }
    }

    /** The move a rejection reports against, resolved without advancing anything. */
    private static AbilityProgram.Move rejectedMove(CastRequest req, AbilityProgram program)
    {
        if (req.kind == CastRequest.Kind.MOVE)
            return req.moveIndex >= 0 && req.moveIndex < program.moves.length ? program.moves[req.moveIndex] : null;
        return program.timeline.length > 0 ? program.timeline[0] : null;
    }

    /**
     * A rejected request: a busy lane may be BUFFERED rather than lost (step 7), and everything
     * else fizzles and runs the author's {@code OnFail}.
     *
     * <p>The move is resolved BEFORE the verdict is reported, so a cooldown, lane or not-learned
     * rejection reaches {@code OnFail} too — those used to return with moveIndex -1 and no handler,
     * which is exactly the "I pressed it and nothing happened" case feedback is for.
     */
    private static CastResult reject(CastRequest req, AbilityProgram program, CastResult gate)
    {
        // A fork has no door of its own: it reports nothing and runs no handler.
        if (req.kind == CastRequest.Kind.FORK) return gate;

        AbilityProgram.Move rejected = rejectedMove(req, program);
        int slot = AbilityBooks.slotOf(req.store, req.caster, req.abilityId);
        if (gate == CastResult.BUSY && req.buffers() && rejected != null
            && (req.kind != CastRequest.Kind.MOVE || slot >= 0))
        {
            int level = slot >= 0 ? AbilityBooks.level(req.store, req.caster, req.abilityId, program) : 1;
            CastResult buffered = bufferPress(req.store, req.commandBuffer, req.caster, rejected, level, req.door,
                req.abilityId, req.kind == CastRequest.Kind.MOVE ? req.moveIndex : -1,
                req.pressOrdinal, req.chargeSeconds, req.forced);
            if (buffered == CastResult.QUEUED) return buffered;
        }

        int reportIndex = req.kind == CastRequest.Kind.MOVE ? req.moveIndex : (rejected != null ? rejected.index : -1);
        if (CastTrace.active())
            CastTrace.log(req.commandBuffer, req.caster, "cast " + req.abilityId
                + (req.kind == CastRequest.Kind.MOVE ? "#" + req.moveIndex : "")
                + " rejected: " + gate + " (" + req.door + ")");
        fizzle(req.commandBuffer, req.caster, program, req.abilityId, reportIndex, gate);
        runFail(req.store, req.commandBuffer, req.caster, program, rejected, gate);
        return gate;
    }

    /**
     * The held-input minimum, gated before anything commits. The ability door applies it only to a
     * MANUAL press (no other door supplies a hold) and announces the under-charge; the move door
     * applies it always and historically stayed silent.
     */
    private static boolean underMinimumCharge(CastRequest req, AbilityProgram program,
                                              AbilityProgram.Move move, int slot, int level)
    {
        ScaledFloat chargeMin;
        if (req.kind == CastRequest.Kind.ABILITY)
        {
            if (req.door != Door.MANUAL) return false;
            AbilityProgram.State state = currentState(req.store, req.caster, program, req.abilityId);
            chargeMin = state != null && state.chargeMinSeconds != null ? state.chargeMinSeconds : move.chargeMinSeconds;
        }
        else if (req.kind == CastRequest.Kind.MOVE) chargeMin = move.chargeMinSeconds;
        else return false;

        if (chargeMin == null) return false;
        float minCharge = chargeMin.get(level);
        if (minCharge <= 0.0f || req.chargeSeconds >= minCharge) return false;
        if (req.kind == CastRequest.Kind.ABILITY)
            fizzle(req.commandBuffer, req.caster, program, req.abilityId, move.index, CastResult.NOT_CHARGED);
        return true;
    }

    /**
     * The committing half: resolve the charge onto a fresh context, run the program's GATE
     * (action-only gate design — its leading pure actions), then spend, stamp and start.
     */
    private static CastResult commit(CastRequest req, AbilityProgram program, AbilityProgram.Move move, int slot, int level)
    {
        Store<EntityStore> store = req.store;
        CommandBuffer<EntityStore> commandBuffer = req.commandBuffer;
        World world = store.getExternalData().getWorld();
        long tick = world.getTick();
        int tps = world.getTps();

        AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
        AbilityContext ctx = pool.acquire();
        ctx.begin(store, commandBuffer, req.caster, program, level, pool.nextCastId());
        ctx.slot = slot;
        ctx.fromTrigger = req.door == Door.TRIGGER;
        ctx.pressOrdinal = req.pressOrdinal;
        if (req.kind == CastRequest.Kind.MOVE) ctx.moveIndex = req.moveIndex;

        // >= 0: applied to the bank AFTER a successful payload (a Require failure keeps the charge).
        float bankWriteback = resolveCharge(req, program, move, ctx, tick, tps);
        try
        {
            seedTargets(ctx, req.seededTarget);
            // THE GATE: the program's leading pure actions — IAbilityCost{Consume:false} checks,
            // guards — run NOW, before any charge is spent or windup starts. A failing gate runs
            // OnFail and commits nothing.
            move.runGate(ctx);
            if (ctx.result != CastResult.OK)
            {
                FailReason why = ctx.failReason;
                fizzle(ctx, program.id, move.index, ctx.result);   // before the downgrade — it wipes the reason
                ctx.clearFailure();
                if (CastTrace.active())
                    CastTrace.log(commandBuffer, req.caster, "cast " + program.id
                        + (req.kind == CastRequest.Kind.MOVE ? "/" + move.name : "")
                        + " gate failed (" + req.door + ", " + why + ")");
                if (req.kind != CastRequest.Kind.FORK) runFail(ctx, move);
                return CastResult.FAILED;
            }

            // A HELD press on a chargeable move opens with a CHARGE segment, and its cooldown waits
            // for that segment to complete: the press has not committed to anything yet, and a hold
            // released under its minimum — or abandoned entirely — must leave the slot untouched.
            //
            // Applies to EVERY door, not just the move door. This used to be gated on Kind.MOVE, so
            // an ability-door held press with a charge segment spent its cooldown at the press and
            // an abandoned hold still cost one — the same bug the move door had already fixed.
            // ChargeBehavior.commitPendingCooldown resolves the pool from move.usesSlotCharges, so
            // it already handles the ability pool correctly; only this guard was in the way.
            boolean deferCooldown = req.door == Door.HELD && move.charge != null;
            int cooldownTicks = cooldownTicksFor(ctx, program, move, req, tps);
            long betweenTicks = betweenTicksFor(ctx, program, move, req, level, tps);
            if (!deferCooldown) spendCooldown(req, program, move, slot, tick, tps, cooldownTicks, betweenTicks);

            if (CastTrace.active())
                CastTrace.log(commandBuffer, req.caster, "cast " + program.id
                    + (req.kind == CastRequest.Kind.MOVE ? "/" + move.name
                        : move.synthetic && move.nextMoveIndex >= 0 ? " stage " + move.index : "")
                    + " (" + req.door + (ctx.chargeFraction < 1.0f ? String.format(", charge %.2f", ctx.chargeFraction) : "") + ")");

            // The cast is committing: host-mod ACTIVATE handlers stamp whatever they need onto it.
            castDispatch(store).run(CastPhase.ACTIVATE, store, commandBuffer, req.caster, ctx, program, move, ctx.castId);

            // A fork never suspends: it runs its payload inline and ignores any windup/channel, so
            // the host channel's lane is never contended, and its END follows immediately rather
            // than through the cast container.
            if (req.kind == CastRequest.Kind.FORK)
            {
                CastRuntime.runPayload(ctx, program, move);
                castDispatch(store).run(CastPhase.END, store, commandBuffer, req.caster, ctx, program, move, ctx.castId);
                return CastResult.OK;
            }

            startTimeline(ctx, program, move, req.door, req.seededTarget);
            if (deferCooldown && ctx.lastStartedAnchor instanceof Cast started && started.isCharging())
            {
                started.pendingCooldownTicks = cooldownTicks;
                started.pendingBetweenTicks = betweenTicks;
            }
            if (ctx.result != CastResult.OK)
            {
                // A Require in the payload fizzled the cast: keep the charge bank and run OnFail
                // (clear the flag first so the handler's own actions run instead of aborting).
                fizzle(ctx, program.id, move.index, ctx.result);
                ctx.clearFailure();
                runFail(ctx, move);
            }
            else
            {
                if (bankWriteback >= 0.0f) AbilityBooks.setChargeBank(req.commandBuffer, req.caster, bankWriteback, tick);
                // OnCastOther is decoupled: a successful non-trigger cast announces itself, and
                // TriggerSystems.OnCastOther dispatches the reacting abilities.
                if (req.announces()) commandBuffer.invoke(req.caster, new AbilityCastEvent(program));
            }
            return CastResult.OK;
        }
        finally
        {
            pool.release(ctx);
        }
    }

    /**
     * Resolves the held-input window onto {@code ctx}.
     *
     * @return the charge-bank write-back fraction, or -1 when nothing is banked
     */
    private static float resolveCharge(CastRequest req, AbilityProgram program, AbilityProgram.Move move,
                                       AbilityContext ctx, long tick, int tps)
    {
        if (req.kind == CastRequest.Kind.FORK) return -1.0f;

        ScaledFloat chargeMax;
        if (req.kind == CastRequest.Kind.ABILITY)
        {
            // The ability door charges only on a MANUAL press; no other door supplies a hold.
            if (req.door != Door.MANUAL) return -1.0f;
            if (!req.held())
            {
                ChargeRuntime.applyBoostOnly(ctx, move.charge, req.chargeSeconds);
                return -1.0f;
            }
            AbilityProgram.State state = currentState(req.store, req.caster, program, req.abilityId);
            chargeMax = state != null && state.chargeMaxSeconds != null ? state.chargeMaxSeconds : move.chargeMaxSeconds;
        }
        else
        {
            if (!req.held() || move.chargeMaxSeconds == null)
            {
                ChargeRuntime.applyBoostOnly(ctx, move.charge, req.chargeSeconds);
                return -1.0f;
            }
            chargeMax = move.chargeMaxSeconds;
        }

        float maxCharge = chargeMax != null ? ctx.scaled(chargeMax) : 0.0f;
        float held = ChargeRuntime.effectiveHeld(ctx, program, move.charge, req.chargeSeconds, maxCharge, tick, tps);
        // Native charge bank (the persisted "combo" charge), gated by the ability declaring a
        // ChargeBank: a USE move (Consume=true) adds the banked charge so a pre-focused tap advances
        // chargeLevel then spends it; a BUILD move (Consume=false) banks its own charge and keeps it.
        float bankWriteback = -1.0f;
        if (program.hasChargeBank && maxCharge > 0.0f)
            bankWriteback = move.chargeBankConsume ? 0.0f : Math.min(program.chargeBankMax, held / maxCharge);
        ChargeRuntime.resolve(move.charge, held, maxCharge, ctx);
        return bankWriteback;
    }

    // ======================== COOLDOWN (one scope rule, read off the move) ========================
    //
    // Which POOL a cast spends is the move's own {@code usesSlotCharges}: synthetic timeline moves,
    // combo stages and a state's Default ride the ability's slot charge model; authored named moves
    // keep their independent per-move timer. That flag already drove the deferred-charge commit
    // (ChargeBehavior) and the HUD (CooldownView), while castMove's immediate branch ignored it and
    // always spent the move pool — so a Default move, whose move cooldown is 0, spent NOTHING while
    // the HUD showed the slot cooldown ticking. The three now agree.

    /** The cooldown this cast arms, in ticks, on whichever pool the move rides. */
    private static int cooldownTicksFor(AbilityContext ctx, AbilityProgram program, AbilityProgram.Move move,
                                        CastRequest req, int tps)
    {
        if (!move.usesSlotCharges) return Math.max(0, Math.round(ctx.scaled(move.cooldownSeconds) * tps));
        AbilityProgram.State state = currentState(req.store, req.caster, program, req.abilityId);
        ScaledFloat cdScaled = state != null && state.cooldownSeconds != null ? state.cooldownSeconds : program.cooldownSeconds;
        return Math.max(0, Math.round(ctx.scaled(cdScaled) * tps));
    }

    /** The inter-spend gate for the same pool, in ticks; 0 = none. */
    private static long betweenTicksFor(AbilityContext ctx, AbilityProgram program, AbilityProgram.Move move,
                                        CastRequest req, int level, int tps)
    {
        if (!move.usesSlotCharges)
            return move.betweenSeconds != null ? Math.max(0, Math.round(ctx.scaled(move.betweenSeconds) * tps)) : 0L;
        return betweenGateTicks(ctx, program, req.store, req.caster, req.abilityId, level);
    }

    /**
     * Spends it. Creative skips only the cooldown GATE (in the precheck), never the spend —
     * consuming keeps the charge model's refill bookkeeping consistent. A slotless forced cast has
     * no book slot to charge against, so it skips this entirely.
     */
    private static void spendCooldown(CastRequest req, AbilityProgram program, AbilityProgram.Move move,
                                      int slot, long tick, int tps, int cooldownTicks, long betweenTicks)
    {
        if (slot < 0) return;
        if (move.usesSlotCharges)
        {
            if (cooldownTicks > 0) AbilityBooks.consumeCharge(req.commandBuffer, req.caster, req.abilityId, tick, cooldownTicks, tps, betweenTicks);
        }
        else if (cooldownTicks > 0 || betweenTicks > 0)
            AbilityBooks.consumeMoveCharge(req.commandBuffer, req.caster, req.abilityId, move.index, program.moves.length, tick, cooldownTicks, betweenTicks);
    }

    /**
     * Starts a move's timeline (shared by every door and by {@link #castMove}). The shape
     * decisions moved into the compiled SEGMENT plan: {@link CastRuntime#begin} walks it, runs
     * the payload inline when nothing ahead of it suspends — the one-shot fast path, still zero
     * allocations and no lane — and otherwise acquires the lane and arms the first segment that
     * does.
     */
    static void startTimeline(AbilityContext ctx, AbilityProgram program, AbilityProgram.Move move,
                              Door door, Ref<EntityStore> seededTarget)
    {
        Cast cast = buildCast(ctx, program, move, door, seededTarget);
        Cast started = CastRuntime.begin(ctx, program, move, cast, door == Door.HELD);
        if (started == null)
        {
            // Either nothing suspended (a one-shot: the payload already ran) or the lane rejected
            // it in a same-tick race the precheck could not see. Costs stay spent either way —
            // the same class of race the old attach path had. Pool it and move on.
            ctx.store.getResource(RunnerService.getResourceType()).release(cast);
            // The cast is OVER, right here — it never entered CastState, so CastOps.end will never
            // see it and this is the only place its teardown can be announced. A one-shot is the
            // COMMON case (every instant ability), so an END handler that only fired for suspending
            // casts would miss most of them.
            castDispatch(ctx.store).run(CastPhase.END, ctx.store, ctx.commandBuffer, ctx.caster, ctx, program, move, ctx.castId);
            return;
        }
        ctx.lastStartedAnchor = started;
    }

    private static Cast buildCast(AbilityContext ctx, AbilityProgram program, AbilityProgram.Move move,
                                  Door door, Ref<EntityStore> seededTarget)
    {
        Cast cast = ctx.store.getResource(RunnerService.getResourceType()).acquireCast();
        cast.lane = move.lane;
        cast.band = move.band;
        cast.caster = ctx.caster;
        cast.self = ctx.self;
        cast.program = program;
        cast.moveIndex = AbilityProgram.encodeMoveRef(move);
        cast.slot = ctx.slot;
        cast.level = ctx.level;
        cast.castId = ctx.castId;
        cast.chargeFraction = ctx.chargeFraction;
        cast.chargeLevel = ctx.chargeLevel;
        cast.fromTrigger = ctx.fromTrigger;
        cast.seededTarget = seededTarget;
        cast.pressOrdinal = ctx.pressOrdinal;
        if (door == Door.HELD) cast.flags |= Cast.FLAG_HELD;
        return cast;
    }

    /**
     * The ONE trigger entry for plain event sources (design doc 7): every matching
     * ability-level door ACTIVATES its ability, every matching move CASTS itself, with
     * {@code seedTarget} seeded. Serves every event family — damage, death, cast, signal —
     * so the event systems shrink to "identify owner + build the payload + call this".
     *
     * <p>{@code family} pins both the bit to dispatch and the type of {@code payload}, so a
     * source cannot hand one family another's payload (see {@link TriggerFamily}); pass null
     * for a {@code Void} family, whose bit alone is the whole event. The walk itself
     * (passive-mask gate, per-slot scopes, variant gating) lives in {@link TriggerDispatch};
     * stateful sources use that directly with their own matcher.
     *
     * <p>{@code owner} is the entity whose abilities may fire (the attacker for ON_KILL /
     * ON_DEALT_DAMAGE, the victim for ON_DEATH / ON_DAMAGE_TAKEN); it is null-checked in
     * the dispatch so callers pass a possibly-absent source directly. {@code skipAbilityId},
     * when set, excludes that ability from firing (OnCastOther must not re-trigger the
     * ability that was just cast).
     */
    public static <P> void fireTrigger(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> owner,
                                       TriggerFamily<P> family, P payload,
                                       Ref<EntityStore> seedTarget, String skipAbilityId)
    {
        TriggerDispatch.dispatch(store, commandBuffer, owner, family, payload,
            seedTarget, skipAbilityId, TriggerDispatch.ALL_SLOTS);
    }


    /** Ends a held/channeled cast: completes the channel (Execute still runs) next tick. */
    public static void endChannel(Store<EntityStore> store, Ref<EntityStore> caster, String abilityId)
    {
        CastQueries.endChannels(store, caster, abilityId, false);
    }

    /**
     * Ends only a channel that was opened through {@link Door#HELD} — the press door closing.
     *
     * <p>Deliberately narrower than {@link #endChannel}: a slot button releasing its press must not
     * cut short a TIMED channel of the same ability that some other door started, so the HELD flag
     * is what separates "the input I am holding" from "a channel that happens to be running".
     *
     * @return whether a held channel was actually ended — the caller consumes the release when it was
     */
    public static boolean endHeldChannel(Store<EntityStore> store, Ref<EntityStore> caster, String abilityId)
    {
        return CastQueries.endChannels(store, caster, abilityId, true);
    }

    // ==================== MOVES (bind dispatch; design 3/6) ====================

    /**
     * Resolves which move a named slot casts right now — on slot + variant bits + unlock
     * ONLY (action-only gate design): dispatch never evaluates a guard or a cost, so a
     * move you meant but can't cast reports feedback (its gate aborts, OnFail runs)
     * instead of silently casting its fallback. An override written by SetMoveSlot wins
     * while its variant/unlock still match; otherwise it is CLEARED here and dispatch
     * falls back to defaults. Defaults walk the moves declared on this bind in
     * declaration order and pick the first that is unlocked with all Variants bits set.
     *
     * @return the move index, or -1 when nothing on this slot resolves.
     */
    public static int resolveMove(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                                  AbilityProgram program, int slot, String slotName)
    {
        if (program == null) return -1;
        return resolveMoveAtBind(store, commandBuffer, caster, program, slot, program.bindIndex(slotName));
    }

    /** Interned-ordinal press path — no string touches a hot press (see SlotRegistry). */
    public static int resolveMoveAtOrdinal(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                                           AbilityProgram program, int slot, int ordinal)
    {
        if (program == null) return -1;
        return resolveMoveAtBind(store, commandBuffer, caster, program, slot, program.bindIndexForOrdinal(ordinal));
    }

    private static int resolveMoveAtBind(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                                         AbilityProgram program, int slot, int bindIndex)
    {
        if (!program.hasMoves() || slot < 0) return -1;

        // The slot's CURRENT state, resolved once. This is the whole reason state-scoped moves
        // work where a "State:" variant could not: variants are computed per ENTITY, but state
        // lives per BOOK SLOT — and the slot is right here in hand. Programs that scope no moves
        // short-circuit to 0, which every move matches, so they pay nothing for the feature.
        int stateBit = AbilityBooks.stateBit(commandBuffer, caster, program.id, program);

        // Variant bits read LIVE (one component fetch + bools) and only when some
        // candidate is actually variant-gated — always fresh, never a stale watcher.
        int variantBits = -1;
        ResolvedSlots slots = commandBuffer.getComponent(caster, ResolvedSlots.getComponentType());
        if (slots != null && bindIndex >= 0)
        {
            int override = slots.override(program, bindIndex);
            if (override >= 0)
            {
                AbilityProgram.Move move = program.moves[override];
                boolean variantOk = move.variantMask == 0
                    || ((variantBits = Variants.compute(commandBuffer, caster)) & move.variantMask) == move.variantMask;
                // The state test joins the self-heal: a SetMoveSlot override left pointing into
                // the state you just LEFT is exactly as stale as one whose variant stopped
                // matching, and without this the slot would stay stuck on a move the current
                // state does not have.
                if (variantOk && AbilityProgram.inState(move, stateBit) && AbilityBooks.isStateUsable(commandBuffer, caster, program.id, move.unlockIndex, program))
                    return override;
                slots.clearOverride(program, bindIndex); // stale state/variant/lock — self-heal to defaults
            }
        }
        if (bindIndex < 0) return -1;
        for (AbilityProgram.Move move : program.moves)
        {
            if (move.bindIndex != bindIndex) continue;
            if (!AbilityProgram.inState(move, stateBit)) continue;
            if (move.variantMask != 0)
            {
                if (variantBits < 0) variantBits = Variants.compute(commandBuffer, caster);
                if ((variantBits & move.variantMask) != move.variantMask) continue;
            }
            if (!AbilityBooks.isStateUsable(commandBuffer, caster, program.id, move.unlockIndex, program)) continue;
            return move.index;
        }
        return -1;
    }

    /** The inter-spend gate ticks for a slot's cooldown (CooldownDef BetweenSeconds), 0 = none. */
    private static long betweenGateTicks(AbilityContext ctx, AbilityProgram program, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId, int level)
    {
        AbilityProgram.State state = currentState(access, ref, program, abilityId);
        ScaledFloat between = state != null && state.betweenSeconds != null ? state.betweenSeconds : program.betweenSeconds;
        return between != null ? Math.max(0, Math.round(ctx.scaled(between) * ctx.tps())) : 0;
    }

    /**
     * The read-only gate for a resolved move — everything {@link #castMove} would
     * reject BEFORE the move's own program runs (learned/unlocked/lanes/cooldown),
     * plus a pure probe of the move's leading gate actions (optimistic charge), so a
     * press that could never pay/qualify is rejected before any hold begins. The cast
     * itself re-runs the gate with the real resolved charge.
     */
    public static CastResult precheckMove(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                                          String abilityId, int moveIndex)
    {
        return precheckMove(store, commandBuffer, caster, abilityId, moveIndex, -1, 1.0f);
    }

    /**
     * {@link #precheckMove} at a KNOWN charge instead of an optimistic one: {@code probeChargeLevel}
     * &ge; 0 runs the gate at exactly that many completed tiers (and that fraction), so the
     * answer is "would a release RIGHT NOW cast?" rather than "could any hold ever cast?". Pass -1
     * for the optimistic press-time probe.
     *
     * <p>This is what a live charge readout must ask. The optimistic form deliberately says OK to a
     * press whose charge gate is not satisfied yet — that is the whole reason a hold is allowed to
     * begin — so a HUD using it would report "ready" from the first tick and never change.
     */
    public static CastResult precheckMove(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                                          String abilityId, int moveIndex, int probeChargeLevel, float probeChargeFraction)
    {
        return precheckMove(store, commandBuffer, caster, abilityId, moveIndex, probeChargeLevel, probeChargeFraction, null);
    }

    /**
     * @param resolved out-cell for the program the PRECHECK walk settled on — see the twin on
     *                 {@link #precheck}. Null on the probe paths, which cast nothing.
     */
    private static CastResult precheckMove(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                                           String abilityId, int moveIndex, int probeChargeLevel, float probeChargeFraction,
                                           AbilityProgram[] resolved)
    {
        AbilityProgram program = AbilityDefinitions.programFor(store, caster, abilityId);
        if (program == null || moveIndex < 0 || moveIndex >= program.moves.length) return CastResult.UNKNOWN_ABILITY;
        int slot = AbilityBooks.slotOf(store, caster, abilityId);
        if (slot < 0) return CastResult.NOT_LEARNED;
        if (!AbilityBooks.isCastable(store, caster, abilityId, program)) return CastResult.DISABLED;
        AbilityProgram.Move move = program.moves[moveIndex];
        if (!AbilityBooks.isStateUsable(commandBuffer, caster, program.id, move.unlockIndex, program)) return CastResult.LOCKED;
        int level = AbilityBooks.level(store, caster, abilityId, program);
        CastResult laneGate = checkLanes(store, commandBuffer, caster, move, level, Door.MANUAL);
        if (laneGate != CastResult.OK) return laneGate;

        CastAttempt walked = castDispatch(store).run(CastPhase.PRECHECK, store, commandBuffer, caster, null, program, move, 0L);
        if (walked != null)
        {
            if (walked.isFailed()) return walked.result();
            // Same read-back as the ability-level gate. A substitution is always the same ability,
            // so the move INDEX carries over — but the substituted program owns its own moves array,
            // and the bounds test is what keeps a mismatched swap from throwing on the press path.
            AbilityProgram swapped = walked.program();
            if (swapped != null && moveIndex < swapped.moves.length)
            {
                program = swapped;
                move = program.moves[moveIndex];
                level = AbilityBooks.level(store, caster, abilityId, program);
                if (resolved != null) resolved[0] = program;
            }
        }

        World world = store.getExternalData().getWorld();
        AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
        AbilityContext ctx = pool.acquire();
        ctx.begin(store, commandBuffer, caster, program, level, 0L);
        ctx.slot = slot;
        try
        {
            // Read through ctx so a Calculator-form move Cooldown.Seconds resolves against live state.
            long definedMoveCd = Math.max(0, Math.round(ctx.scaled(move.cooldownSeconds) * world.getTps()));
            if (!AbilityBooks.isMoveReady(store, caster, abilityId, moveIndex, world.getTick(), definedMoveCd, AbilityProgram.chargesAt(move.maxChargesScaled, move.maxCharges, level)) && !isCreative(store, caster)) return CastResult.ON_COOLDOWN;

            // Press-time gate probe: OnStart is compiler-guaranteed pure, so it can run
            // here read-only — an unaffordable/ineligible press is rejected BEFORE a chargeable
            // move starts its hold (no more charging a full chant just to fizzle at release).
            // Charge-dependent guards probe OPTIMISTICALLY (fraction 1.0 from begin(), chargeLevel
            // at the move's top tier): a press only fails when NO hold could satisfy the gate.
            if (!move.onStart.isEmpty())
            {
                ctx.chargeLevel = probeChargeLevel >= 0
                    ? probeChargeLevel
                    : (move.chargeThresholds != null ? move.chargeThresholds.length : 0);
                if (probeChargeLevel >= 0) ctx.chargeFraction = probeChargeFraction;
                move.runGate(ctx);
                if (ctx.result != CastResult.OK)
                {
                    // A read-only probe: no fizzle event. The real activation re-runs this gate
                    // and announces there — reporting here would double-fire on every press.
                    CastResult failed = ctx.result;
                    ctx.clearFailure();
                    return failed == CastResult.FAILED ? CastResult.CONDITION_FAILED : failed;
                }
            }
            return CastResult.OK;
        }
        finally
        {
            pool.release(ctx);
        }
    }

    /**
     * Runs a move's authored {@code OnFail} handler OUTSIDE a cast — the press-time seam for a
     * gate rejection. A press is gated by {@link #precheckMove}, which returns before
     * {@link #castMove} ever acquires a context, so without this the handler an author wrote for
     * "can't pay / doesn't qualify" would only ever fire on a payload failure. Returns true when a
     * handler actually ran, so the caller can drop its generic chat line and let the authored
     * feedback (the stamina-bar flash, a Notify toast) own the failure.
     */
    public static boolean runMoveFailHandler(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                                             String abilityId, int moveIndex)
    {
        AbilityProgram program = AbilityDefinitions.programFor(store, caster, abilityId);
        if (program == null || moveIndex < 0 || moveIndex >= program.moves.length) return false;
        return runFail(store, commandBuffer, caster, program, program.moves[moveIndex], CastResult.FAILED);
    }

    public static CastResult castMove(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                                      String abilityId, int moveIndex, Ref<EntityStore> seededTarget)
    {
        return castMove(store, commandBuffer, caster, abilityId, moveIndex, seededTarget, SlotRegistry.NONE, -1.0f);
    }

    public static CastResult castMove(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                                      String abilityId, int moveIndex, Ref<EntityStore> seededTarget, int pressOrdinal)
    {
        return castMove(store, commandBuffer, caster, abilityId, moveIndex, seededTarget, pressOrdinal, -1.0f);
    }

    /**
     * Casts one authored MOVE: gates like {@link #precheckMove}, spends the ability's
     * shared costs plus the move's own, arms its independent cooldown timer, and starts
     * its full timeline — moves own complete programs now (windup/channel/recovery and,
     * via a root {@code Chargeable}, held-input charging), the R29 Execute-only
     * limitation is gone. {@code chargeSeconds} is the held-input time (-1 = none).
     */
    public static CastResult castMove(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                                      String abilityId, int moveIndex, Ref<EntityStore> seededTarget,
                                      int pressOrdinal, float chargeSeconds)
    {
        return castMove(store, commandBuffer, caster, abilityId, moveIndex, seededTarget, pressOrdinal, chargeSeconds, Door.MANUAL);
    }

    /**
     * Door-aware variant: a move-level event trigger (OnTickInterval) casts through
     * {@code Door.TRIGGER}, which queues nothing (a busy lane just skips the pulse) and
     * suppresses the cast announcement so reactive listeners don't see the cadence.
     */
    public static CastResult castMove(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                                      String abilityId, int moveIndex, Ref<EntityStore> seededTarget,
                                      int pressOrdinal, float chargeSeconds, Door door)
    {
        return submit(new CastRequest(store, commandBuffer, caster, abilityId)
            .move(moveIndex).door(door).charge(chargeSeconds).target(seededTarget).ordinal(pressOrdinal));
    }

    // ==================== the held press (design: charging IS the cast) ====================
    //
    // A hold used to be a per-ordinal scratch on ResolvedSlots, ticked by the interaction, with the
    // cast only coming into existence at release — which is why the charge HUD needed a feed of its
    // own and why a slot that re-resolved mid-hold could hand the release a different move. The
    // hold is now the cast's first SEGMENT: the press starts it, the segment ticks itself, and the
    // release simply completes it. What is left here is the three things an INPUT can say.

    /**
     * The live charge on this press ordinal, or null. Ordinal-keyed because that is what an input
     * is: one button, one hold.
     */
    public static Cast chargingCast(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster, int ordinal)
    {
        CastState casts = commandBuffer.getComponent(caster, CastState.getComponentType());
        if (casts == null) return null;
        for (int i = 0; i < casts.count(); i++)
        {
            Cast cast = casts.at(i);
            if (!cast.isEnding() && cast.pressOrdinal == ordinal && cast.isCharging()) return cast;
        }
        return null;
    }

    /**
     * The button came up: complete the hold, so the cast walks on into whatever the move declares
     * next (a wind-up, a channel, or straight to its payload). A hold released under the move's
     * MinSeconds fails there instead, running its OnFail.
     *
     * <p>Deadlined rather than ended inline so the completion runs on the cast tick like every
     * other segment end — and so a release landing on the same tick as an AUTO-FIRE finds the
     * charge already gone and does nothing, which is how that race resolves.
     *
     * @return whether a hold was actually released — the caller consumes the press when it was
     */
    public static boolean releaseCharge(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                        Ref<EntityStore> caster, int ordinal)
    {
        Cast cast = chargingCast(commandBuffer, caster, ordinal);
        if (cast == null) return false;
        cast.endTick = store.getExternalData().getWorld().getTick();
        return true;
    }

    /**
     * The press was abandoned — cancelled, dropped, or resolved as a TAP that meant something else
     * entirely. The hold is INTERRUPTED, so no payload runs, no cooldown arms and no deferred cost
     * is spent: the press leaves no trace, which is what lets a tap still mean "select".
     *
     * @return whether a hold was actually cancelled
     */
    public static boolean cancelCharge(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                       Ref<EntityStore> caster, int ordinal)
    {
        Cast cast = chargingCast(commandBuffer, caster, ordinal);
        if (cast == null) return false;
        CastState casts = commandBuffer.getComponent(caster, CastState.getComponentType());
        if (casts != null) CastOps.end(store, commandBuffer, caster, casts, cast, RunnerOps.END_INTERRUPT);
        return true;
    }

    /** The ability's current named state (for per-state charge/cooldown), or null when stateless. */
    private static AbilityProgram.State currentState(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                                     AbilityProgram program, String abilityId)
    {
        if (program == null || !program.hasStates()) return null;
        return program.state(AbilityBooks.state(access, ref, abilityId, program.defaultStateName));
    }

    /**
     * Fires a channel's FORK ability as a one-shot beside the running channel (the native
     * Wielding {@code Forks.Primary} — press attack while guarding to bash). Retained as
     * the legacy alias until content authors moves/binds directly: the fork's gate runs,
     * cooldown is spent, the payload runs inline, and any windup/channel on the fork
     * ability is IGNORED — so the host channel's lane is never contended.
     */
    /**
     * Moves a slot into another state THE WAY THE STATE MACHINE MEANS IT — the leaving state's
     * OnExit, then the write, then the entered state's OnEnter — for callers outside a cast:
     * the mode wheels, whose slices used to write {@code book.setState} raw and so skipped both
     * hooks entirely. That was silent and getting worse: any state that grows an OnEnter works
     * from a ChangeState and does nothing when picked from a menu, which is the same state
     * reached two ways behaving differently.
     *
     * <p>Runs the hooks on a FRESH context, unlike {@link ChangeStateAction}, which runs them on
     * the casting one so OnEnter can see that cast's targets and charge. A menu click has no cast
     * behind it and nothing to inherit, which is why the two cannot share an implementation.
     *
     * @return false when the state is unknown or not unlocked — the slot is left untouched
     */
    public static boolean changeState(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                      Ref<EntityStore> caster, AbilityProgram program,
                                      int slot, String stateName)
    {
        if (program == null || slot < 0) return false;
        AbilityProgram.State target = program.state(stateName);
        if (target == null || !AbilityBooks.isStateUsable(store, caster, program.id, target.index, program)) return false;

        AbilityProgram.State current = currentState(store, caster, program, program.id);
        int level = AbilityBooks.level(store, caster, program.id, program);
        AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
        AbilityContext ctx = pool.acquire();
        ctx.begin(store, commandBuffer, caster, program, level, pool.nextCastId());
        ctx.slot = slot;
        try
        {
            if (current != null && current != target) current.onExit.run(ctx);
            // No lock-bit refresh to pair with the write any more: "is the current state usable"
            // is computed at the point of asking (AbilityBooks.isCastable), so a state change has
            // nothing left to keep in step.
            AbilityBooks.setState(commandBuffer, caster, program.id, stateName);
            target.onEnter.run(ctx);
            return true;
        }
        finally
        {
            pool.release(ctx);
        }
    }

    /**
     * Fires a channel's FORK ability as a one-shot beside the running channel (the native Wielding
     * {@code Forks.Primary} — press attack while guarding to bash): the fork's gate runs, cooldown
     * is spent, the payload runs inline, and any windup/channel on the fork ability is IGNORED, so
     * the host channel's lane is never contended.
     */
    public static CastResult activateFork(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster,
                                          String abilityId, boolean forced)
    {
        return submit(new CastRequest(store, commandBuffer, caster, abilityId).fork().forced(forced));
    }

    private static void seedTargets(AbilityContext ctx, Ref<EntityStore> seededTarget)
    {
        ctx.clearTargets();
        if (seededTarget != null && seededTarget.isValid()) ctx.addTarget(seededTarget, null);
    }
}
