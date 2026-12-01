package me.antir.abilityframework.builtin.ability7.runtime;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.protocol.InteractionState;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.protocol.MovementStates;
import com.hypixel.hytale.server.core.entity.movement.MovementStatesComponent;
import com.hypixel.hytale.server.core.modules.physics.component.Velocity;
import com.hypixel.hytale.server.core.entity.InteractionChain;
import com.hypixel.hytale.server.core.entity.InteractionManager;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.interaction.InteractionModule;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.api.CastAttempt;
import me.antir.abilityframework.builtin.ability7.compile.CompiledAbility;
import me.antir.abilityframework.builtin.ability7.component.Owned;
import me.antir.abilityframework.builtin.ability7.compile.CompiledMove;
import me.antir.abilityframework.builtin.ability7.compile.Tokens;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.component.CastState;
import me.antir.abilityframework.builtin.ability7.core.Ability7Config;
import me.antir.abilityframework.builtin.ability7.core.progression.Progression;
import me.antir.abilityframework.builtin.ability7.core.progression.XpKinds;
import me.antir.abilityframework.builtin.ability7.core.status.combat.CombatStatuses;
import me.antir.abilityframework.builtin.ability7.core.status.combat.Stunned;
import me.antir.abilityframework.builtin.ability7.expr.Symbol;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.List;

/**
 * The cast state machine (D1, D2) and the one end funnel (D11).
 *
 * <pre>
 * Idle ─press─▶ Gate ─▶ Charge (stage 0..N, Hang) ────release─▶ Decide
 *                                                              ├─ Charge ≥ MinStages → Activate → Active? → Recover → Idle
 *                                                              └─ else → Undercharged policy → Idle
 *       Active ends by Duration (Until: Time), letting go (Until: Release) or pressing again (Until: Press)
 *       any phase ─cancel/interrupt/damage/other click/swap─▶ End(reason) → Idle
 * </pre>
 *
 * Players reach it through the generated shell's verbs; NPCs, commands and triggers call
 * {@link #press}/{@link #release}/{@link #stop}/{@link #cancel} directly and the server times
 * everything. Stages are always timed by the server: a client step entered early changes nothing,
 * and a release is clamped to what the server's clock allows plus a grace.
 */
public final class Casts
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    public enum Refusal { NONE, NOT_READY, UNKNOWN_MOVE, DISABLED, COOLDOWN, COST, LANE_BUSY, BLOCKED, NO_COMBO, SILENCED, SEALED }

    private Casts() {}

    /**
     * A line in the server log when the config's Debug is on. A call on a hot path, or one whose
     * arguments cost something to make, is guarded with {@link #tracing} so they are not built for nothing.
     */
    public static void trace(String format, Object... args)
    {
        if (tracing()) LOGGER.atInfo().log("[ability7] trace: " + String.format(format, args));
    }

    public static boolean tracing() {
        return Ability7.config().debug();
    }

    // ======================== PROBE ========================
    /**
     * Whether a move could start right now. Pure: reads baked data, takes nothing. HUD, NPC AI and the
     * binder call it freely.
     */
    public static Refusal canCast(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                  AbilitySet set, @Nullable CastState cast, int slot, int moveIndex)
    {
        if (cast == null || slot < 0 || slot >= set.count()) return Refusal.NOT_READY;
        AbilitySet.Instance inst = set.get(slot);
        CompiledAbility ab = inst.resolved;
        if (ab == null || inst.dirty) return Refusal.NOT_READY;
        if (moveIndex < 0 || moveIndex >= ab.moves.length) return Refusal.UNKNOWN_MOVE;
        if (!inst.moveEnabled(moveIndex)) return Refusal.DISABLED;
        CompiledMove move = ab.moves[moveIndex];
        long now = store.getExternalData().getWorld().getTick();
        if (silenced(access, ref, now)) return Refusal.SILENCED;
        if (sealed(access, ref, move.tags, ab.index, now)) return Refusal.SEALED;
        if (move.comboAfter >= 0 && comboClosesAt(store, access, ref, set, slot, move, now) <= now) return Refusal.NO_COMBO;
        if (!ready(inst, move, moveIndex, now)) return Refusal.COOLDOWN;

        CastState.Lane lane = cast.lane(move.lane);
        if (!lane.idle())
        {
            CompiledMove active = activeMove(set, lane);
            if (active != null && blocks(active, move)) return Refusal.BLOCKED;
            if (active != null && !interrupts(move, active) && !(lane.slot == slot && move.comboAfter == active.index) && !recoverEnding(store, lane, now))
                return Refusal.LANE_BUSY;
        }
        if (!affordable(store, access, ref, set, slot, move)) return Refusal.COST;
        return Refusal.NONE;
    }

    /** A {@code Seal} standing against this move's labels ({@code SealOps}); the ability that placed it is spared. */
    static boolean sealed(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tags, int ability, long now)
    {
        if (Ability7.sealsType() == null) return false;
        var seals = access.getComponent(ref, Ability7.sealsType());
        return seals != null && !seals.isEmpty() && seals.refuses(tags, ability, now);
    }

    /** The tick a timed seal lifts, or {@link Long#MAX_VALUE}. */
    public static long sealLifts(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref)
    {
        var seals = Ability7.sealsType() != null ? access.getComponent(ref, Ability7.sealsType()) : null;
        return seals != null ? seals.nextLift() : Long.MAX_VALUE;
    }

    /** A stun with {@code Silence} refuses every cast; the binder hears it as a refusal and rebinds when it lifts. */
    static boolean silenced(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long now)
    {
        Stunned stun = CombatStatuses.STUNNED.get(access, ref, now);
        return stun != null && stun.silences();
    }

    /** The tick a silencing stun lifts, or {@link Long#MAX_VALUE} when there is none to wait for. */
    public static long silencedUntil(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long now)
    {
        Stunned stun = CombatStatuses.STUNNED.get(access, ref, now);
        return stun != null && stun.silences() ? stun.until() : Long.MAX_VALUE;
    }

    /** Cooldown or pool check, refilling a pool whose recharge has come due. */
    static boolean ready(AbilitySet.Instance inst, CompiledMove move, int m, long now)
    {
        // A pool's readyTick is its Between: the least gap between two spends.
        if (inst.readyTick[m] > now) return false;
        if (move.charges <= 0) return true;
        return inst.poolCharges[m] > 0 || (inst.poolNextTick[m] > 0 && inst.poolNextTick[m] <= now);
    }

    /**
     * The tick a combo move stops being offered: its lead move's last activation plus
     * {@code Combo.Within}. In the past (or 0) when the lead has not activated recently.
     */
    public static long comboClosesAt(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                     AbilitySet set, int slot, CompiledMove move, long now)
    {
        AbilitySet.Instance inst = set.get(slot);
        if (move.comboAfter < 0 || move.comboAfter >= inst.activatedTick.length) return Long.MAX_VALUE;
        long at = inst.activatedTick[move.comboAfter];
        if (at <= 0) return 0L;
        A7World world = store.getResource(Ability7.worldType());
        EffectContext ctx = world.acquire().castFrame(store, access, ref, set, slot, move, null, -1);
        try
        {
            return at + Math.max(1L, ctx.ticks(move.comboWithin.eval(ctx)));
        }
        finally
        {
            world.release(ctx);
        }
    }

    private static boolean affordable(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                      AbilitySet set, int slot, CompiledMove move)
    {
        if (move.costStats.length == 0) return true;
        A7World world = store.getResource(Ability7.worldType());
        EffectContext ctx = world.acquire().castFrame(store, access, ref, set, slot, move, null, -1);
        try
        {
            // Only what the press pays is checked at it; an activation price is the release's to refuse.
            for (int i = 0; i < move.costStats.length; i++)
            {
                if (move.costGate[i] && have(ctx, ref, move.costStats[i]) < move.costAmounts[i].eval(ctx)) return false;
            }
            return true;
        }
        finally
        {
            world.release(ctx);
        }
    }

    private static boolean interrupts(CompiledMove incoming, CompiledMove active) {
        return (incoming.interrupting & active.tags) != 0L || (active.interruptedBy & incoming.tags) != 0L;
    }

    private static boolean blocks(CompiledMove active, CompiledMove incoming) {
        return (active.blocking & incoming.tags) != 0L || (incoming.blockedBy & active.tags) != 0L;
    }

    /**
     * A Recover within {@code RecoverGraceSeconds} of its end. The client times its own chain (a Chain
     * step's RunTime) and fires a queued click the moment it ends, which reaches the server a tick or two
     * before the server's Recover is over; refusing it there would eat the very click the queue kept.
     */
    private static boolean recoverEnding(Store<EntityStore> store, CastState.Lane lane, long now)
    {
        if (lane.phase != CastState.RECOVER) return false;
        int tps = Math.max(1, store.getExternalData().getWorld().getTps());
        return lane.phaseEndTick - now <= Math.round(Ability7.config().recoverGrace() * tps);
    }

    /** How a Recover ends when it runs out: Released for an instant move, Completed after an Active phase. */
    private static EndReason recoverEnd(CompiledMove move) {
        return move.duration.isConst() && move.duration.constValue() <= 0f && !move.isSustained() ? EndReason.Released : EndReason.Completed;
    }

    /** The move a packed binding-table entry stands for, or null when it no longer resolves. */
    @Nullable
    public static CompiledMove boundMove(AbilitySet set, int packed)
    {
        if (packed < 0) return null;
        int slot = CastState.slotOf(packed), move = CastState.moveOf(packed);
        if (slot >= set.count()) return null;
        CompiledAbility ab = set.get(slot).resolved;
        return ab != null && move < ab.moves.length ? ab.moves[move] : null;
    }

    @Nullable
    public static CompiledMove activeMove(AbilitySet set, CastState.Lane lane)
    {
        if (lane.slot < 0 || lane.slot >= set.count()) return null;
        CompiledAbility ab = set.get(lane.slot).resolved;
        return ab != null && lane.move >= 0 && lane.move < ab.moves.length ? ab.moves[lane.move] : null;
    }

    // ======================== PRESS ========================
    /**
     * Starts a move: other-click cancels, gate check, gate costs, {@code OnStart}, then the charge
     * stages (or straight to activation for an uncharged move).
     *
     * @param chainId the interaction chain driving it, or -1 for the server driver
     */
    public static Refusal press(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                int slot, int moveIndex, int driver, int chainId)
    {
        return press(store, access, ref, slot, moveIndex, driver, chainId, 0f, 0);
    }

    /**
     * @param lead ticks of the charge already spent before the press reached the server's clock (a slot key's commit
     *             hold): the cast is dated that far back, so the first stage lands when it would have from the key-down
     */
    public static Refusal press(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                int slot, int moveIndex, int driver, int chainId, int lead)
    {
        return press(store, access, ref, slot, moveIndex, driver, chainId, 0f, lead);
    }

    /** @param carry the Charge an uncharged move activates with (a deck's card reads how far its string move was charged) */
    private static Refusal press(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                 int slot, int moveIndex, int driver, int chainId, float carry, int lead)
    {
        AbilitySet set = access.getComponent(ref, Ability7.abilitySetType());
        CastState cast = access.getComponent(ref, Ability7.castStateType());
        if (set == null) return Refusal.NOT_READY;
        Bake.bake(set);
        if (cast != null) otherClick(store, access, ref, set, cast, slot, moveIndex);
        Refusal r = canCast(store, access, ref, set, cast, slot, moveIndex);
        if (r != Refusal.NONE)
        {
            trace("press %s#%d refused: %s", set.get(slot).id, moveIndex, r);
            return r;
        }

        AbilitySet.Instance inst = set.get(slot);
        CastAttempt attempt = new CastAttempt(inst.id, inst.abilityIndex, inst.resolved.moves[moveIndex].name, moveIndex, inst.resolved.labelMask, driver);
        access.invoke(ref, attempt);
        if (attempt.isCancelled())
        {
            trace("press %s#%d refused by a CastAttempt system: %s", inst.id, moveIndex, attempt.refusal());
            return attempt.refusal();
        }
        if (tracing()) trace("press %s/%s (%s)", inst.id, inst.resolved.moves[moveIndex].name, driver == CastState.DRIVER_SHELL ? "key" : "server");
        CompiledMove move = inst.resolved.moves[moveIndex];
        CastState.Lane lane = cast.lane(move.lane);
        long now = store.getExternalData().getWorld().getTick();
        if (!lane.idle())
        {
            // A press the grace let through a Recover ends it as the Recover would have, not as an interruption.
            CompiledMove ending = recoverEnding(store, lane, now) ? activeMove(set, lane) : null;
            end(store, access, ref, move.lane, ending != null ? recoverEnd(ending) : EndReason.Interrupted);
        }

        lane.reset();
        lane.phase = CastState.CHARGE;
        lane.slot = slot;
        lane.move = moveIndex;
        lane.driver = driver;
        lane.castId = cast.nextCastId++;
        lane.token = new CastToken(ref, lane.castId, inst.abilityIndex, moveIndex, inst.resolved.labelMask);
        lane.token.join();
        lane.startTick = lane.phaseStartTick = lane.stageStartTick = now;
        lane.chainId = chainId;
        // How it was moving at the press: carried from a settled Dodge-key press, else read now.
        CastState.Pending stamp = STAMP.get();
        if (stamp != null)
        {
            lane.moveX = stamp.moveX;
            lane.moveZ = stamp.moveZ;
            lane.moved = stamp.moved;
            lane.aimYaw = stamp.yaw;
            lane.aimPitch = stamp.pitch;
            lane.steer = stamp.steer;
        }
        else
        {
            Vector3d mv = new Vector3d();
            lane.moved = moving(access, ref, mv);
            lane.moveX = (float) mv.x;
            lane.moveZ = (float) mv.z;
            lane.aimYaw = lane.aimPitch = Float.NaN;
            lane.steer = -1;
        }
        lane.lastChainTick = now;
        if (lane.everyNext.length < move.everyIntervals.length) lane.everyNext = new long[move.everyIntervals.length];
        // An optional charge exists only while one of its stage decks has a card for this player.
        boolean charging = Decks.charges(set, inst, move);
        lane.charging = charging;

        A7World world = store.getResource(Ability7.worldType());
        EffectContext ctx = world.acquire().castFrame(store, access, ref, set, slot, move, lane, move.lane);
        int start = 0;
        try
        {
            pay(ctx, ref, move, lane, true);
            move.onStart.run(ctx);
            if (charging)
            {
                start = Math.max(0, Math.min(move.stages.length, Math.round(move.startStage.eval(ctx))));
                if (driver == CastState.DRIVER_SERVER) Presentation.play(access, ref, start >= move.stages.length && move.holdAnimation != null ? move.holdAnimation : move.chargeAnimation);
                startTimers(ctx, move, lane, CompiledMove.PHASE_CHARGE, false);
            }
        }
        finally
        {
            world.release(ctx);
        }
        if (lane.idle() || lane.castId != cast.nextCastId - 1) return Refusal.NONE;

        if (charging)
        {
            // Banked stages count as reached without replaying their OnReach.
            lane.stage = start;
            if (lane.stageLen.length != move.stages.length) lane.stageLen = new long[move.stages.length];
            for (int i = 0; i < move.stages.length; i++) lane.stageLen[i] = stageTicks(store, access, ref, set, slot, move, lane, i);
            lane.nextStageTick = start < move.stages.length ? now + stageTicks(store, access, ref, set, slot, move, lane, start) : Long.MAX_VALUE;
            if (lead > 0 && lane.nextStageTick != Long.MAX_VALUE)
            {
                // Never past the first stage: the hold only ever spends part of it.
                int back = (int) Math.min(lead, lane.nextStageTick - now - 1);
                lane.startTick -= back;
                lane.phaseStartTick -= back;
                lane.stageStartTick -= back;
                lane.nextStageTick -= back;
            }
            lane.nextWakeTick = lane.nextStageTick;
            if (start >= move.stages.length && !move.hang) release(store, access, ref, move.lane, -1);
        }
        else if ((move.chain != null || (move.token != Tokens.NONE && inst.resolved.specials != null)) && driver == CastState.DRIVER_SHELL)
        {
            // An instant string: the chain's own release says which swing (or special) the client plays, one step on.
            lane.nextWakeTick = now + Ability7.config().chainLostTicks() + 1;
        }
        else activate(store, access, ref, set, cast, move.lane, carry);
        set.markDirty(AbilitySet.DIRTY_BIND);
        return Refusal.NONE;
    }

    /** Presses a move by ability id and move name. Convenience for commands and NPC code. */
    public static Refusal press(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                String abilityId, @Nullable String moveName, int driver)
    {
        AbilitySet set = access.getComponent(ref, Ability7.abilitySetType());
        if (set == null) return Refusal.NOT_READY;
        Bake.bake(set);
        int slot = set.slotOf(abilityId);
        if (slot < 0 || set.get(slot).resolved == null) return Refusal.NOT_READY;
        CompiledAbility ab = set.get(slot).resolved;
        int move = moveName != null ? ab.moveIndex(moveName) : (ab.moves.length > 0 ? 0 : -1);
        return press(store, access, ref, slot, move, driver, -1);
    }

    // ======================== DOUBLE TAP ========================
    /**
     * Records a press of {@code pressed}'s key and, when it is the second within {@code TapWindow}, returns
     * the ability's {@code Taps: 2} move on that key whose condition holds (or null). The first press
     * already did its own thing; whatever it left charging on that key ends (Cancelled) so the double
     * tap replaces it, as Pull Orb's Maximum arm does.
     */
    @Nullable
    public static CompiledMove doubleTap(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                         AbilitySet set, CastState cast, int slot, CompiledMove pressed)
    {
        return pressed.input == null ? null : doubleTap(store, access, ref, set, cast, slot, pressed, pressed.input);
    }

    /**
     * @param key the key physically pressed. Under {@code FocusKeys} every slot key presses a {@code Use}
     *            move, so the taps are counted per key: slot 1 then slot 2 is not a double tap.
     */
    @Nullable
    public static CompiledMove doubleTap(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                         AbilitySet set, CastState cast, int slot, CompiledMove pressed, InteractionType key)
    {
        if (pressed.input == null) return null;
        int k = key.ordinal();
        long now = store.getExternalData().getWorld().getTick();
        long last = cast.lastPress[k];
        cast.lastPress[k] = now;
        int tps = Math.max(1, store.getExternalData().getWorld().getTps());
        if (last <= 0 || now - last > Math.round(Ability7.config().tapWindow() * tps)) return null;

        CompiledMove m = tapMove(store, access, ref, set, slot, pressed.input);
        if (m != null)
        {
            trace("double tap %s -> %s", pressed.name, m.name);
            // A third tap starts over rather than tapping again.
            cast.lastPress[k] = 0;
            for (int l = 0; l < CastState.LANES; l++)
            {
                CastState.Lane lane = cast.lane(l);
                CompiledMove running = activeMove(set, lane);
                if (lane.slot == slot && running != null && running.input == pressed.input && lane.phase == CastState.CHARGE)
                    end(store, access, ref, l, EndReason.Cancelled);
            }
        }
        return m;
    }

    /** The ability's {@code Taps: 2} move on {@code input} whose condition holds now, or null. */
    @Nullable
    private static CompiledMove tapMove(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                        AbilitySet set, int slot, InteractionType input)
    {
        AbilitySet.Instance inst = set.get(slot);
        CompiledAbility ab = inst.resolved;
        if (ab == null) return null;
        A7World world = store.getResource(Ability7.worldType());
        for (CompiledMove m : ab.moves)
        {
            if (m.taps != 2 || m.input != input || !inst.moveEnabled(m.index)) continue;
            if (m.when != null)
            {
                EffectContext ctx = world.acquire().castFrame(store, access, ref, set, slot, m, null, -1);
                try
                {
                    if (!m.when.test(ctx)) continue;
                }
                finally
                {
                    world.release(ctx);
                }
            }
            return m;
        }
        return null;
    }

    /** Whether a second press of {@code key} would run a double tap (the slot key's {@code Use} taps under focus). */
    public static boolean doubleTapOffered(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                           AbilitySet set, int slot, InteractionType key)
    {
        if (tapMove(store, access, ref, set, slot, key) != null) return true;
        return Ability7.config().focusKeys() && tapMove(store, access, ref, set, slot, InteractionType.Use) != null;
    }

    // ======================== DODGE KEY ========================
    /**
     * Whether a press of this move waits to be told apart from a run. The Dodge key is the sprint key:
     * the client reports the same edge for a dodge tap and for starting to sprint. A charged or held
     * move on it is a hold anyway, so only instant moves settle.
     */
    public static boolean settles(CompiledMove move) {
        return move.input == InteractionType.Dodge && !move.hasCharge() && !move.isSustained();
    }

    /**
     * Parks a Dodge-key press (ArcaneContent's {@code Inputs/Dodge.json} policy). From a stop it waits
     * {@code DodgeSettleStill} for the sprint flag to light; in motion a tap lights the flag only while
     * held, so it waits {@code DodgeSettleMoving} and then polls until the flag clears. Sprinting at the
     * verdict means it was a run: nothing fires and nothing is spent.
     */
    public static void defer(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                             CastState cast, int slot, int moveIndex)
    {
        Ability7Config cfg = Ability7.config();
        int tps = Math.max(1, store.getExternalData().getWorld().getTps());
        long now = store.getExternalData().getWorld().getTick();
        CastState.Pending p = cast.pending;
        // The client re-sends the press while the key is held. A train past the allowance is a hold,
        // and its last press would otherwise fire the moment the key comes up.
        if (now > p.trainExpiry) p.train = 0;
        p.train++;
        p.trainExpiry = now + Math.max(1, Math.round(cfg.dodgeMemory() * tps));
        if (p.train > cfg.dodgeAllowance())
        {
            trace("dodge key: press %d of a train, a held key", p.train);
            p.active = false;
            return;
        }
        Vector3d move = new Vector3d();
        boolean moving = moving(access, ref, move);
        p.active = true;
        p.slot = slot;
        p.move = moveIndex;
        p.moveX = (float) move.x;
        p.moveZ = (float) move.z;
        p.moved = moving;
        p.steer = now - cast.lastSteerTick <= 2 ? cast.lastSteer : -1;
        p.pressTick = now;
        HeadRotation head = access.getComponent(ref, HeadRotation.getComponentType());
        p.yaw = head != null ? head.getRotation().yaw() : Float.NaN;
        p.pitch = head != null ? head.getRotation().pitch() : Float.NaN;
        p.decideTick = now + Math.max(1, Math.round((moving ? cfg.dodgeSettleMoving() : cfg.dodgeSettleStill()) * tps));
        p.pollsLeft = moving ? cfg.dodgePolls() : 0;
        trace("dodge key: parked (%s, moving %.2f,%.2f)", moving ? "moving" : "still", move.x, move.z);
    }

    /** The settling press's verdict, once it is due: fire it, poll again, or drop it as a run. */
    public static void settle(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, CastState cast, long now)
    {
        CastState.Pending p = cast.pending;
        if (!p.active || now < p.decideTick) return;
        // The steer report rides the client's next sync; give it a few ticks rather than fall back to velocity.
        if (p.steer < 0 && now - p.pressTick < STEER_WAIT_TICKS)
        {
            p.decideTick = now + 1;
            return;
        }
        boolean conflict = sprinting(access, ref);
        if (conflict && p.pollsLeft-- > 0)
        {
            int tps = Math.max(1, store.getExternalData().getWorld().getTps());
            p.decideTick = now + Math.max(1, Math.round(Ability7.config().dodgePollEvery() * tps));
            return;
        }
        p.active = false;
        if (conflict || (now <= p.trainExpiry && p.train > Ability7.config().dodgeAllowance()))
        {
            trace("dodge key: dropped (%s)", conflict ? "still sprinting" : "train ran past the allowance");
            return;
        }
        trace("dodge key: fires");
        // A real press: forget the train, so two deliberate dodges in a row both fire.
        p.train = 0;
        STAMP.set(p);
        try
        {
            press(store, access, ref, p.slot, p.move, CastState.DRIVER_SERVER, -1);
        }
        finally
        {
            STAMP.remove();
        }
    }

    /** Ticks a settling press waits for the client's steer report before deciding on velocity alone. */
    private static final int STEER_WAIT_TICKS = 8;

    /** The client reported how its keys steered for the press now settling. */
    public static void steered(CastState cast, com.hypixel.hytale.protocol.MovementDirection dir, long now)
    {
        // The check runs just BEFORE the gate parks the press, so it is kept for the park to pick up.
        cast.lastSteer = dir.ordinal();
        cast.lastSteerTick = now;
        if (cast.pending.active) cast.pending.steer = dir.ordinal();
        trace("dodge key: steering %s", dir);
    }

    /** The settled press whose movement the cast it becomes should keep (worlds tick on their own threads). */
    private static final ThreadLocal<CastState.Pending> STAMP = new ThreadLocal<>();

    /**
     * Horizontal movement into {@code out}: the client's reported velocity for a player (so the keys
     * held), the physics velocity otherwise. Velocities are in blocks per second (walking reads about 4.3).
     *
     * @return false when it is standing still
     */
    public static boolean moving(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, Vector3d out)
    {
        out.set(0, 0, 0);
        Velocity v = access.getComponent(ref, Velocity.getComponentType());
        if (v == null) return false;
        Vector3d c = v.getClientVelocity();
        double x = c.x, z = c.z;
        if (x * x + z * z < STILL_SPEED * STILL_SPEED)
        {
            x = v.getX();
            z = v.getZ();
            if (x * x + z * z < STILL_SPEED * STILL_SPEED) return false;
        }
        out.set(x, 0, z);
        return true;
    }

    /** Below this horizontal speed (blocks per second) an entity counts as standing still. */
    private static final double STILL_SPEED = 0.5;

    private static boolean sprinting(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref)
    {
        MovementStatesComponent c = access.getComponent(ref, MovementStatesComponent.getComponentType());
        MovementStates m = c != null ? c.getMovementStates() : null;
        return m != null && m.sprinting;
    }

    /** Another key pressed: every running cast that cancels on other clicks ends, unless it is this very move. */
    private static void otherClick(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                   AbilitySet set, CastState cast, int slot, int moveIndex)
    {
        for (int l = 0; l < CastState.LANES; l++)
        {
            CastState.Lane lane = cast.lane(l);
            if (lane.idle() || lane.phase == CastState.RECOVER || (lane.slot == slot && lane.move == moveIndex)) continue;
            CompiledMove running = activeMove(set, lane);
            if (running != null && running.cancelOnOtherClick) end(store, access, ref, l, EndReason.Interrupted);
        }
    }

    private static long stageTicks(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                   AbilitySet set, int slot, CompiledMove move, CastState.Lane lane, int stage)
    {
        A7World world = store.getResource(Ability7.worldType());
        EffectContext ctx = world.acquire().castFrame(store, access, ref, set, slot, move, lane, move.lane);
        try
        {
            float scale = Ability7.extensions().chargeScale(access, ref, set.get(slot).id, move.name);
            return Math.max(1L, ctx.ticks(move.stages[stage].time().eval(ctx) * scale));
        }
        finally
        {
            world.release(ctx);
        }
    }

    // ======================== RELEASE ========================
    /**
     * The release signal. Only acts on a charging lane.
     *
     * @param clientStages stages the client claims (its {@code Charging} bracket), or -1 to use the
     *                    server's own count; a claim is clamped to the server clock plus a grace
     * @return false when the release ended the cast without firing (fizzle, cancel, server fail)
     */
    public static boolean release(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                  int laneIndex, int clientStages)
    {
        return release(store, access, ref, laneIndex, clientStages, -1, -1);
    }

    /**
     * @param chainStep the {@code Chain} step the client chose and is already playing, or -1 to let the
     *                  server pick (and, for the server driver, animate) the next one
     * @param special   the Specials slot the client is playing instead, or -1
     */
    public static boolean release(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                  int laneIndex, int clientStages, int chainStep, int special)
    {
        AbilitySet set = access.getComponent(ref, Ability7.abilitySetType());
        CastState cast = access.getComponent(ref, Ability7.castStateType());
        if (set == null || cast == null) return false;
        CastState.Lane lane = cast.lane(laneIndex);
        if (lane.phase != CastState.CHARGE) return lane.phase != CastState.IDLE;
        CompiledMove move = activeMove(set, lane);
        if (move == null)
        {
            end(store, access, ref, laneIndex, EndReason.ServerFail);
            return false;
        }

        long now = store.getExternalData().getWorld().getTick();
        int tps = Math.max(1, store.getExternalData().getWorld().getTps());
        long grace = Math.round(Ability7.config().releaseGrace() * tps);

        // What the server's clock allows, with grace; reaching it fires the stages not yet fired.
        int allowed = lane.stage;
        long t = lane.nextStageTick;
        while (allowed < move.stages.length && t != Long.MAX_VALUE && now + grace >= t)
        {
            allowed++;
            if (allowed < move.stages.length) t += stageTicks(store, access, ref, set, lane.slot, move, lane, allowed);
        }
        // No claim (a plain release, or a Hang-false charge letting itself go as its last stage ends): the server's
        // clock with grace decides, since the client's step can end a tick before the server marks the stage.
        int charged = clientStages >= 0 ? Math.min(clientStages, allowed) : allowed;
        while (lane.stage < charged && lane.phase == CastState.CHARGE) advanceStage(store, access, ref, set, cast, laneIndex, move, now);
        if (lane.phase != CastState.CHARGE) return false;

        // A claim below the server's count wins: the client already plays what it saw (a tap's swing
        // rather than the charged one), and claiming less can only cost the player.
        lane.charge = clientStages >= 0 ? Math.min(lane.stage, clientStages) : lane.stage;
        lane.chainStep = chainStep;
        lane.special = special;
        lane.chargeTime = (now - lane.startTick) / (float) tps;
        lane.chargeRatio = move.stages.length == 0 ? 1f : lane.charge / (float) move.stages.length;
        // SteerOnRelease: the movement check the shell put in front of this release has just reported the keys
        // (the server waits for it), so the cast goes off the way they steer now, not the way they did at the press.
        if (move.steerOnRelease && now - cast.lastSteerTick <= 2) lane.steer = cast.lastSteer;

        A7World world = store.getResource(Ability7.worldType());
        EffectContext ctx = world.acquire().castFrame(store, access, ref, set, lane.slot, move, lane, laneIndex);
        int min;
        try
        {
            min = Math.round(move.minStages.eval(ctx));
        }
        finally
        {
            world.release(ctx);
        }
        if (lane.charge < min)
        {
            switch (move.undercharged)
            {
                case FIZZLE:
                    end(store, access, ref, laneIndex, EndReason.Fizzled);
                    return false;
                case CANCEL:
                    end(store, access, ref, laneIndex, EndReason.Cancelled);
                    return false;
                default:
                    break;
            }
        }
        return activate(store, access, ref, set, cast, laneIndex, lane.charge);
    }

    /** Activation costs, cooldown, {@code OnActivate}, then Active, Recover or the end. */
    private static boolean activate(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                    AbilitySet set, CastState cast, int laneIndex, float charge)
    {
        CastState.Lane lane = cast.lane(laneIndex);
        CompiledMove move = activeMove(set, lane);
        if (move == null) return false;
        AbilitySet.Instance inst = set.get(lane.slot);
        int castId = lane.castId;
        long now = store.getExternalData().getWorld().getTick();
        lane.charge = charge;
        if (lane.move < inst.activatedTick.length) inst.activatedTick[lane.move] = now;
        CompiledMove.ChainStep chained = null;
        int reached = Math.round(charge);
        byte token = move.tokenFor(reached);
        if (token != Tokens.NONE && inst.resolved.specials != null)
        {
            // A press pattern this press completes plays its special instead and leaves the special's C<slot>;
            // anything else leaves the press's own token.
            int tps = Math.max(1, store.getExternalData().getWorld().getTps());
            Decks.SpecialCard special = Decks.match(set, inst, token, now, tps);
            // A player's client already shows a special or not (its binding); the server only confirms it.
            if (special != null && lane.driver == CastState.DRIVER_SHELL && special.slot() != lane.special) special = null;
            if (special == null && lane.special >= 0) trace("special %d claimed but the presses do not spell it", lane.special);
            if (special != null)
            {
                Decks.press(inst, Tokens.combo(special.slot()), now, tps);
                return playCard(store, access, ref, cast, laneIndex, move, special.card());
            }
            Decks.press(inst, token, now, tps);
        }
        CompiledMove.Chain chain = move.chainFor(reached);
        if (chain != null && chain.isDeck())
        {
            // A deck string hands the lane to the card the step lands on; no card to play = the move's own activation.
            List<Decks.Card> cards = Decks.cards(set, inst, chain);
            if (!cards.isEmpty()) return playCard(store, access, ref, cast, laneIndex, move, cards.get(pickStep(store, inst, lane, chain, cards.size(), now)));
            lane.chainStep = 0;
        }
        else if (chain != null) chained = chain.steps()[pickStep(store, inst, lane, chain, chain.steps().length, now)];
        else lane.chainStep = 0;

        A7World world = store.getResource(Ability7.worldType());
        EffectContext ctx = world.acquire().castFrame(store, access, ref, set, lane.slot, move, lane, laneIndex);
        float duration, recover;
        try
        {
            if (!pay(ctx, ref, move, lane, false))
            {
                world.release(ctx);
                ctx = null;
                end(store, access, ref, laneIndex, EndReason.ServerFail);
                return false;
            }
            if (!move.cooldownManual) applyCooldown(inst, move, lane.move, ctx, 1f);
            if (lane.driver == CastState.DRIVER_SERVER)
            {
                CompiledMove.Anim clip = chained != null ? chained.animation() : move.activateAnimation;
                if (clip != null) Presentation.play(access, ref, clip);
                else if (chargeAnimates(move)) Presentation.stop(access, ref);
            }
            move.onActivate.run(ctx);
            duration = move.duration.eval(ctx);
            recover = move.recover.eval(ctx);
            if (lane.castId == castId && lane.phase != CastState.IDLE && (duration > 0f || move.isSustained()))
                startTimers(ctx, move, lane, CompiledMove.PHASE_ACTIVE, true);
        }
        finally
        {
            if (ctx != null) world.release(ctx);
        }
        if (inst.resolved != null && inst.resolved.progression.earns(XpKinds.ACTIVATE))
        {
            int slot = set.slotOf(inst.abilityIndex);
            if (slot >= 0) Progression.tap(store, access, ref, set, slot, XpKinds.ACTIVATE, 0f);
        }
        if (lane.phase == CastState.IDLE || lane.castId != castId) return true;

        int tps = Math.max(1, store.getExternalData().getWorld().getTps());
        if (duration > 0f || move.isSustained())
        {
            lane.phase = CastState.ACTIVE;
            lane.phaseStartTick = now;
            lane.phaseEndTick = duration > 0f ? now + Math.max(1, Math.round(duration * tps)) : Long.MAX_VALUE;
            lane.nextAt = 0;
            lane.nextWakeTick = now + 1;
        }
        else if (recover > 0f)
        {
            lane.phase = CastState.RECOVER;
            lane.phaseStartTick = now;
            lane.phaseEndTick = now + Math.round(recover * tps);
            lane.nextWakeTick = lane.phaseEndTick;
        }
        else end(store, access, ref, laneIndex, EndReason.Released);
        set.markDirty(AbilitySet.DIRTY_BIND);
        return true;
    }

    /**
     * The step of {@code chain} (of {@code n}) this release runs, written to the lane (the {@code Chain} term).
     * A player's client already chose it and plays it (a native {@code Chaining} step); otherwise (the server
     * driver, or a pick out of range) the server continues its own string: the next step within
     * {@code Within}, else the first. Kept per move and release bracket.
     */
    private static int pickStep(Store<EntityStore> store, AbilitySet.Instance inst, CastState.Lane lane, CompiledMove.Chain chain, int n, long now)
    {
        int bracket = Math.min(Math.round(lane.charge), AbilitySet.Instance.CHAIN_BRACKETS - 1);
        int key = lane.move * AbilitySet.Instance.CHAIN_BRACKETS + bracket;
        int step = lane.chainStep;
        if (step < 0 || step >= n)
        {
            step = 0;
            if (key < inst.chainLast.length)
            {
                int tps = Math.max(1, store.getExternalData().getWorld().getTps());
                long last = inst.chainTick[key];
                if (last > 0 && now - last <= Math.round(chain.within() * tps)) step = (inst.chainLast[key] + 1) % n;
            }
        }
        if (key < inst.chainLast.length)
        {
            inst.chainLast[key] = step;
            inst.chainTick[key] = now;
        }
        lane.chainStep = step;
        return step;
    }

    /**
     * Plays a deck's card in place of the string move: the move ends (Released; its gate costs stay paid) and
     * the card's move starts on the same lane and chain, driven as the move was and carrying its Charge, so
     * the card's hooks run at the card's own level and params and read how far the press was charged. For a
     * player the client is already playing the card's swing, so nothing is animated here.
     */
    private static boolean playCard(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                    CastState cast, int laneIndex, CompiledMove move, Decks.Card card)
    {
        CastState.Lane lane = cast.lane(laneIndex);
        int driver = lane.driver, chainId = lane.chainId;
        float charge = lane.charge;
        if (tracing()) trace("deck %s plays %s (step %d, charge %d)", move.name, card.ability().id, lane.chainStep, Math.round(charge));
        end(store, access, ref, laneIndex, EndReason.Released);
        Refusal r = press(store, access, ref, card.slot(), card.move().index, driver, chainId, charge, 0);
        if (r != Refusal.NONE) trace("deck card %s refused: %s", card.ability().id, r);
        return r == Refusal.NONE;
    }

    /**
     * Starts the timers that run in {@code phase}. Entering Active, a timer already running since the
     * charge keeps its rhythm; the rest first fire one interval in.
     */
    private static void startTimers(EffectContext ctx, CompiledMove move, CastState.Lane lane, int phase, boolean keepRunning)
    {
        for (int i = 0; i < move.everyIntervals.length; i++)
        {
            if ((move.everyPhases[i] & phase) == 0) continue;
            if (keepRunning && lane.everyNext[i] != 0L) continue;
            lane.everyNext[i] = ctx.now + Math.max(1L, ctx.ticks(move.everyIntervals[i].eval(ctx)));
        }
    }

    /**
     * Ends a held or toggled move's Active phase: the key was let go ({@code Until: Release}) or pressed
     * again ({@code Until: Press}). Anything else on the lane is left alone.
     */
    public static void stop(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, int laneIndex)
    {
        AbilitySet set = access.getComponent(ref, Ability7.abilitySetType());
        CastState cast = access.getComponent(ref, Ability7.castStateType());
        if (set == null || cast == null) return;
        CastState.Lane lane = cast.lane(laneIndex);
        CompiledMove move = activeMove(set, lane);
        if (move == null || lane.phase != CastState.ACTIVE || !move.isSustained()) return;
        finishActive(store, access, ref, set, lane, laneIndex, move, true);
    }

    // ======================== TICK ========================
    /** One lane's timeouts. Called by {@code CastTickSystem} for active lanes only. */
    public static void tick(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                            AbilitySet set, CastState cast, int laneIndex, long now)
    {
        CastState.Lane lane = cast.lane(laneIndex);
        CompiledMove move = activeMove(set, lane);
        if (move == null)
        {
            end(store, access, ref, laneIndex, EndReason.ServerFail);
            return;
        }
        switch (lane.phase)
        {
            case CastState.CHARGE ->
            {
                if (lane.driver == CastState.DRIVER_SHELL && now - lane.lastChainTick > Ability7.config().chainLostTicks())
                {
                    end(store, access, ref, laneIndex, EndReason.ChainLost);
                    return;
                }
                timers(store, access, ref, set, lane, laneIndex, move, CompiledMove.PHASE_CHARGE, now);
                while (lane.phase == CastState.CHARGE && lane.nextStageTick <= now) advanceStage(store, access, ref, set, cast, laneIndex, move, now);
                if (lane.phase == CastState.CHARGE && lane.stage >= move.stages.length && !move.hang) release(store, access, ref, laneIndex, -1);
            }
            case CastState.ACTIVE ->
            {
                if (move.until == CompiledMove.Until.RELEASE && lane.driver == CastState.DRIVER_SHELL
                    && now - lane.lastChainTick > Ability7.config().chainLostTicks())
                {
                    end(store, access, ref, laneIndex, EndReason.ChainLost);
                    return;
                }
                active(store, access, ref, set, lane, laneIndex, move, now);
            }
            case CastState.RECOVER ->
            {
                if (now >= lane.phaseEndTick) end(store, access, ref, laneIndex, recoverEnd(move));
            }
            default -> {}
        }
    }

    /** Fires the move's timers that run in {@code phase} and are due. */
    private static void timers(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                               AbilitySet set, CastState.Lane lane, int laneIndex, CompiledMove move, int phase, long now)
    {
        int n = move.everyIntervals.length;
        if (n == 0) return;
        boolean due = false;
        for (int i = 0; i < n; i++) due |= (move.everyPhases[i] & phase) != 0 && lane.everyNext[i] != 0L && lane.everyNext[i] <= now;
        if (!due) return;
        int castId = lane.castId;
        A7World world = store.getResource(Ability7.worldType());
        EffectContext ctx = world.acquire().castFrame(store, access, ref, set, lane.slot, move, lane, laneIndex);
        try
        {
            for (int i = 0; i < n && lane.castId == castId && !lane.idle(); i++)
            {
                if ((move.everyPhases[i] & phase) == 0 || lane.everyNext[i] == 0L || lane.everyNext[i] > now) continue;
                move.everyHooks[i].run(ctx);
                lane.everyNext[i] = now + Math.max(1L, ctx.ticks(move.everyIntervals[i].eval(ctx)));
            }
        }
        finally
        {
            world.release(ctx);
        }
    }

    private static void advanceStage(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                     AbilitySet set, CastState cast, int laneIndex, CompiledMove move, long now)
    {
        CastState.Lane lane = cast.lane(laneIndex);
        if (lane.stage >= move.stages.length)
        {
            lane.nextStageTick = Long.MAX_VALUE;
            return;
        }
        CompiledMove.Stage reached = move.stages[lane.stage];
        lane.stage++;
        lane.stageStartTick = now;
        int castId = lane.castId;

        A7World world = store.getResource(Ability7.worldType());
        EffectContext ctx = world.acquire().castFrame(store, access, ref, set, lane.slot, move, lane, laneIndex);
        try
        {
            reached.onReach().run(ctx);
            if (lane.castId == castId && lane.phase == CastState.CHARGE)
            {
                boolean top = lane.stage >= move.stages.length;
                // A player's chain shows the charge itself; only a server-driven cast (NPC, command) is animated from here.
                if (lane.driver == CastState.DRIVER_SERVER) Presentation.play(access, ref, top && move.holdAnimation != null ? move.holdAnimation : reached.animation());
                if (move.announce) Presentation.notify(access, ref, reached.name(), null);
            }
        }
        finally
        {
            world.release(ctx);
        }
        if (lane.phase != CastState.CHARGE || lane.castId != castId) return;
        lane.nextStageTick = lane.stage < move.stages.length ? now + stageTicks(store, access, ref, set, lane.slot, move, lane, lane.stage) : Long.MAX_VALUE;
        lane.nextWakeTick = lane.nextStageTick;
    }

    private static void active(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                               AbilitySet set, CastState.Lane lane, int laneIndex, CompiledMove move, long now)
    {
        int castId = lane.castId;
        timers(store, access, ref, set, lane, laneIndex, move, CompiledMove.PHASE_ACTIVE, now);
        if (lane.castId != castId || lane.phase != CastState.ACTIVE) return;
        if (move.runsModes)
        {
            A7World world = store.getResource(Ability7.worldType());
            EffectContext ctx = world.acquire().castFrame(store, access, ref, set, lane.slot, move, lane, laneIndex);
            try
            {
                ModeDisplay.update(ctx, lane);
            }
            finally
            {
                world.release(ctx);
            }
        }
        if (move.atTimes.length > lane.nextAt)
        {
            A7World world = store.getResource(Ability7.worldType());
            EffectContext ctx = world.acquire().castFrame(store, access, ref, set, lane.slot, move, lane, laneIndex);
            try
            {
                while (lane.nextAt < move.atTimes.length && lane.castId == castId && lane.phase == CastState.ACTIVE
                    && now >= lane.phaseStartTick + ctx.ticks(move.atTimes[lane.nextAt].eval(ctx)))
                    move.atHooks[lane.nextAt++].run(ctx);
            }
            finally
            {
                world.release(ctx);
            }
        }
        if (lane.castId != castId || lane.phase != CastState.ACTIVE || now < lane.phaseEndTick) return;
        finishActive(store, access, ref, set, lane, laneIndex, move, false);
    }

    /**
     * Active is over: Recover if the move has one, else the end. A held move that ran out of Duration
     * while the key is still down has its hold chain cancelled, so the client stops holding too.
     */
    private static void finishActive(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                     AbilitySet set, CastState.Lane lane, int laneIndex, CompiledMove move, boolean byKey)
    {
        if (!byKey && move.until == CompiledMove.Until.RELEASE && lane.driver == CastState.DRIVER_SHELL && lane.chainId >= 0)
            cancelChain(access, ref, lane.chainId);
        long now = store.getExternalData().getWorld().getTick();
        A7World world = store.getResource(Ability7.worldType());
        EffectContext ctx = world.acquire().castFrame(store, access, ref, set, lane.slot, move, lane, laneIndex);
        float recover;
        try
        {
            recover = move.recover.eval(ctx);
        }
        finally
        {
            world.release(ctx);
        }
        if (recover > 0f)
        {
            lane.phase = CastState.RECOVER;
            lane.phaseStartTick = now;
            lane.phaseEndTick = now + Math.round(recover * Math.max(1, store.getExternalData().getWorld().getTps()));
            lane.nextWakeTick = lane.phaseEndTick;
            set.markDirty(AbilitySet.DIRTY_BIND);
        }
        else end(store, access, ref, laneIndex, EndReason.Completed);
    }

    // ======================== DAMAGE ========================
    /**
     * The caster took a hit: a move with {@code FailOnDamage} ends with Damaged; one with
     * {@code Pushback} has its clock pushed back (the next stage while charging; timers, marks and
     * the end while Active).
     */
    public static void damaged(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, float amount)
    {
        AbilitySet set = access.getComponent(ref, Ability7.abilitySetType());
        CastState cast = access.getComponent(ref, Ability7.castStateType());
        if (set == null || cast == null || !cast.anyActive()) return;
        int tps = Math.max(1, store.getExternalData().getWorld().getTps());
        for (int l = 0; l < CastState.LANES; l++)
        {
            CastState.Lane lane = cast.lane(l);
            if (lane.idle() || lane.phase == CastState.RECOVER) continue;
            CompiledMove move = activeMove(set, lane);
            if (move == null) continue;
            if (move.failOnDamage)
            {
                end(store, access, ref, l, EndReason.Damaged);
                continue;
            }
            CompiledMove.Pushback p = move.pushback;
            if (p == null) continue;
            float delay = Math.min(p.delayFor(amount), p.maxTotal() - lane.pushbackTotal);
            if (delay <= 0f) continue;
            lane.pushbackTotal += delay;
            long shift = Math.max(1L, Math.round(delay * tps));
            if (lane.phase == CastState.CHARGE)
            {
                if (lane.nextStageTick != Long.MAX_VALUE) lane.nextStageTick += shift;
                lane.nextWakeTick = lane.nextStageTick;
            }
            else
            {
                lane.phaseStartTick += shift;
                if (lane.phaseEndTick != Long.MAX_VALUE) lane.phaseEndTick += shift;
                for (int i = 0; i < lane.everyNext.length; i++)
                {
                    if (lane.everyNext[i] != 0L) lane.everyNext[i] += shift;
                }
            }
        }
    }

    // ======================== END ========================
    /** Cancels whatever runs on a lane. */
    public static void cancel(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, int laneIndex) {
        end(store, access, ref, laneIndex, EndReason.Cancelled);
    }

    /** Ends every lane, e.g. on death. */
    public static void endAll(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, EndReason reason)
    {
        for (int i = 0; i < CastState.LANES; i++) end(store, access, ref, i, reason);
    }

    /** Ends whatever an ability (by instance slot) has running, e.g. when it leaves the loadout. */
    public static void endAbility(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, int slot, EndReason reason)
    {
        CastState cast = access.getComponent(ref, Ability7.castStateType());
        if (cast == null) return;
        for (int i = 0; i < CastState.LANES; i++)
        {
            if (cast.lane(i).slot == slot) end(store, access, ref, i, reason);
        }
    }

    /**
     * The one funnel. Runs the most specific {@code OnEnd} hook (reason, else its group) and then
     * {@code Any}, applies the move's refund, cooldown and EndOwned policy, and when the server ended a
     * cast the client is still animating, cancels the chain on both sides.
     */
    public static void end(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, int laneIndex, EndReason reason)
    {
        if (laneIndex < 0 || laneIndex >= CastState.LANES) return;
        AbilitySet set = access.getComponent(ref, Ability7.abilitySetType());
        CastState cast = access.getComponent(ref, Ability7.castStateType());
        if (set == null || cast == null) return;
        CastState.Lane lane = cast.lane(laneIndex);
        if (lane.idle()) return;
        CompiledMove move = activeMove(set, lane);
        int chainId = lane.chainId;
        int driver = lane.driver;
        if (tracing()) trace("end %s: %s", move != null ? move.name : "?", reason);

        if (move != null)
        {
            // Hooks see the lane as it was; phase is flipped first so a hook ending it again is a no-op.
            int phase = lane.phase;
            if (phase == CastState.CHARGE)
            {
                // The fizzle is the server's call (the chain no longer predicts it), so its animation is played from here.
                if (reason == EndReason.Fizzled && move.fizzleAnimation != null) Presentation.play(access, ref, move.fizzleAnimation);
                else if (driver == CastState.DRIVER_SERVER && chargeAnimates(move)) Presentation.stop(access, ref);
            }
            lane.phase = CastState.IDLE;
            A7World world = store.getResource(Ability7.worldType());
            EffectContext ctx = world.acquire().castFrame(store, access, ref, set, lane.slot, move, lane, laneIndex);
            try
            {
                Hook specific = move.onEnd[reason.ordinal()];
                if (specific == null) specific = reason.isSuccess() ? move.onEndSuccess : move.onEndCancel;
                specific.run(ctx);
                move.onEndAny.run(ctx);
                if (move.runsModes) ModeDisplay.clear(ctx, lane);

                float refund = move.refund[reason.ordinal()];
                if (refund > 0f && lane.costsPaidAtGate) refund(ctx, ref, move, lane, refund);
                float cd = move.cooldownOn[reason.ordinal()];
                if (!Float.isNaN(cd) && phase == CastState.CHARGE) applyCooldown(set.get(lane.slot), move, lane.move, ctx, cd);
                for (int g : move.endOwned) OwnedApi.endGroup(access, ref, g, EndReason.Recalled);
            }
            catch (RuntimeException e)
            {
                LOGGER.atWarning().withCause(e).log("[ability7] end hook failed for %s", move.name);
            }
            finally
            {
                world.release(ctx);
            }
        }

        if (driver == CastState.DRIVER_SHELL && chainId >= 0 && serverInitiated(reason)) cancelChain(access, ref, chainId);
        CastToken token = lane.token;
        lane.reset();
        set.markDirty(AbilitySet.DIRTY_BIND);
        leave(store, access, token);
    }

    // ======================== THE CAST AS A WHOLE ========================
    /**
     * A queued spawn or seize joins its cast at once, so a move that ends this tick does not settle before
     * the entity exists; the entity inherits the join ({@code Owned.joined}) and a request that comes to
     * nothing gives it back ({@link #leaveQueued}). @return whether it joined (false once the cast settled)
     */
    public static boolean joinQueued(@Nullable CastToken token) {
        return token != null && token.join();
    }

    /** A queued request that came to nothing leaves the cast it joined. */
    public static void leaveQueued(Store<EntityStore> store, @Nullable CastToken token, boolean joined)
    {
        if (joined) leave(store, store, token);
    }

    /** An owned entity's end: it leaves its cast, which may settle the cast. */
    public static void leave(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Owned owned)
    {
        if (!owned.joined) return;
        owned.joined = false;
        leave(store, access, owned.token);
    }

    /** One part of a cast has ended; the last one runs the move's {@code OnSettled} on the caster. */
    private static void leave(Store<EntityStore> store, ComponentAccessor<EntityStore> access, @Nullable CastToken token)
    {
        if (token == null || !token.leave()) return;
        Ref<EntityStore> caster = token.caster;
        if (!caster.isValid()) return;
        AbilitySet set = access.getComponent(caster, Ability7.abilitySetType());
        int slot = set != null ? set.slotOf(token.abilityIndex) : -1;
        if (slot < 0) return;
        CompiledAbility ab = set.get(slot).resolved;
        if (ab == null || token.move < 0 || token.move >= ab.moves.length) return;
        CompiledMove move = ab.moves[token.move];
        if (move.onSettled.isEmpty()) return;
        A7World world = store.getResource(Ability7.worldType());
        EffectContext ctx = world.acquire().castFrame(store, access, caster, set, slot, move, null, -1);
        try
        {
            ctx.castId = token.castId;
            move.onSettled.run(ctx);
        }
        catch (RuntimeException e)
        {
            LOGGER.atWarning().withCause(e).log("[ability7] OnSettled failed for %s", move.name);
        }
        finally
        {
            world.release(ctx);
        }
    }

    /**
     * Ends a cast and everything it set going: its move now, if it is still running, and each entity it
     * (or one of its entities) spawned on that entity's next lifecycle tick, whoever owns it by then.
     *
     * @return false when it had already been dispelled
     */
    public static boolean dispel(Store<EntityStore> store, ComponentAccessor<EntityStore> access, CastToken token, EndReason reason)
    {
        if (!token.kill(reason)) return false;
        Ref<EntityStore> caster = token.caster;
        CastState cast = caster.isValid() ? access.getComponent(caster, Ability7.castStateType()) : null;
        if (cast == null) return true;
        for (int i = 0; i < CastState.LANES; i++)
        {
            if (cast.lane(i).token == token) end(store, access, caster, i, reason);
        }
        return true;
    }

    /** Whether a charge put anything on the Action slot that an unanimated ending must clear. */
    private static boolean chargeAnimates(CompiledMove move)
    {
        if (move.chargeAnimation != null || move.holdAnimation != null) return true;
        for (CompiledMove.Stage s : move.stages)
        {
            if (s.animation() != null) return true;
        }
        return false;
    }

    private static boolean serverInitiated(EndReason r) {
        return r != EndReason.Cancelled && r != EndReason.Fizzled && r != EndReason.ChainLost && r != EndReason.Released && r != EndReason.Completed;
    }

    /** {@code cancelChains} fails the chain on both sides and tells the client, so a held charge stops at once (P4). */
    private static void cancelChain(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, int chainId)
    {
        InteractionManager manager = access.getComponent(ref, InteractionModule.get().getInteractionManagerComponent());
        if (manager == null) return;
        InteractionChain chain = manager.getChains().get(chainId);
        if (chain == null || chain.getServerState() != InteractionState.NotFinished) return;
        manager.cancelChains(chain);
    }

    // ======================== COSTS / COOLDOWNS ========================
    /** Pays the entries due now (the press's, or the activation's); all or nothing. */
    private static boolean pay(EffectContext ctx, Ref<EntityStore> ref, CompiledMove move, CastState.Lane lane, boolean gate)
    {
        int n = move.costStats.length;
        if (n == 0) return true;
        if (lane.paid.length < n) lane.paid = new float[n];
        boolean any = false;
        for (int i = 0; i < n; i++)
        {
            if (move.costGate[i] != gate) continue;
            any = true;
            if (have(ctx, ref, move.costStats[i]) < move.costAmounts[i].eval(ctx)) return false;
        }
        if (!any) return true;
        for (int i = 0; i < n; i++)
        {
            if (move.costGate[i] != gate) continue;
            float amount = move.costAmounts[i].eval(ctx);
            spend(ctx, ref, move.costStats[i], amount);
            lane.paid[i] = amount;
        }
        if (gate) lane.costsPaidAtGate = true;
        return true;
    }

    /** How much of a cost entry's stat (or host resource) the payer holds. */
    public static float have(EffectContext ctx, Ref<EntityStore> ref, int costStat)
    {
        int resource = CompiledMove.costResource(costStat);
        return resource >= 0 ? Ability7.extensions().resource(resource).amount(ctx.access, ref) : ctx.stat(ref, costStat, false);
    }

    /** Takes {@code amount} of a cost entry's stat or resource (a negative amount gives it back). */
    static void spend(EffectContext ctx, Ref<EntityStore> ref, int costStat, float amount)
    {
        int resource = CompiledMove.costResource(costStat);
        if (resource >= 0)
        {
            Ability7.extensions().resource(resource).add(ctx.access, ref, -amount);
            return;
        }
        EntityStatMap stats = ctx.access.getComponent(ref, EntityStatMap.getComponentType());
        if (stats == null) return;
        if (amount >= 0f) stats.subtractStatValue(costStat, amount);
        else stats.addStatValue(costStat, -amount);
    }

    /** Gives back what the press paid (a cancelled charge); an activation price was never taken. */
    private static void refund(EffectContext ctx, Ref<EntityStore> ref, CompiledMove move, CastState.Lane lane, float fraction)
    {
        for (int i = 0; i < move.costStats.length && i < lane.paid.length; i++)
        {
            if (move.costGate[i] && lane.paid[i] > 0f) spend(ctx, ref, move.costStats[i], -lane.paid[i] * fraction);
        }
        Arrays.fill(lane.paid, 0f);
    }

    /**
     * Spends a move's cooldown: a plain cooldown's lock, or a pool's charge. {@code fraction} scales every
     * clock it starts (a fizzle owing a third of the lockout). A pool trickles one charge back per
     * {@code Cooldown}; with {@code Lockout}, spending its last charge locks it for that long and it then
     * refills whole. {@code Between} is the least gap to the next spend either way. A {@code CooldownGroup}
     * spends its shared row and every member sees it.
     */
    static void applyCooldown(AbilitySet.Instance inst, CompiledMove move, int m, EffectContext ctx, float fraction)
    {
        if (m < 0 || m >= inst.readyTick.length) return;
        CompiledAbility ab = inst.resolved;
        int row = move.cooldownRow;
        CompiledMove lead = ab != null && row < ab.moves.length ? ab.moves[row] : move;
        float seconds = lead.cooldown.eval(ctx) * fraction;
        float gap = lead.between != null ? lead.between.eval(ctx) * fraction : 0f;
        if (lead.charges > 0)
        {
            inst.wakeUpkeep();
            if (inst.poolCharges[row] <= 0 && inst.poolNextTick[row] > 0 && inst.poolNextTick[row] <= ctx.now) refill(inst, lead, row, ctx.now);
            inst.poolCharges[row] = Math.max(0, inst.poolCharges[row] - 1);
            float lock = lead.lockout != null ? lead.lockout.eval(ctx) * fraction : 0f;
            if (inst.poolCharges[row] == 0 && lock > 0f)
            {
                inst.poolNextTick[row] = ctx.now + Math.max(1L, ctx.ticks(lock));
                inst.poolLocked[row] = true;
            }
            else if (inst.poolNextTick[row] == 0 && seconds > 0f)
            {
                inst.poolTrickle[row] = Math.max(1L, ctx.ticks(seconds));
                inst.poolNextTick[row] = ctx.now + inst.poolTrickle[row];
            }
        }
        else if (seconds > 0f) inst.readyTick[row] = Math.max(inst.readyTick[row], ctx.now + ctx.ticks(seconds));
        if (gap > 0f) inst.readyTick[row] = Math.max(inst.readyTick[row], ctx.now + ctx.ticks(gap));
        mirror(inst, row);
    }

    /** One charge back (or, after a lockout, all of them); the next trickle is scheduled while the pool is short. */
    private static void refill(AbilitySet.Instance inst, CompiledMove lead, int row, long now)
    {
        int max = row < inst.poolMax.length ? Math.max(1, inst.poolMax[row]) : 1;
        if (inst.poolLocked[row]) inst.poolCharges[row] = max;
        else inst.poolCharges[row] = Math.min(max, inst.poolCharges[row] + 1);
        inst.poolLocked[row] = false;
        inst.poolNextTick[row] = inst.poolCharges[row] < max && inst.poolTrickle[row] > 0 ? now + inst.poolTrickle[row] : 0;
    }

    /** Copies a cooldown row to every move sharing it, so each member reads the same clock. */
    public static void mirror(AbilitySet.Instance inst, int row)
    {
        CompiledAbility ab = inst.resolved;
        if (ab == null) return;
        for (int j = 0; j < ab.moves.length && j < inst.readyTick.length; j++)
        {
            if (j == row || ab.moves[j].cooldownRow != row) continue;
            inst.readyTick[j] = inst.readyTick[row];
            inst.poolCharges[j] = inst.poolCharges[row];
            inst.poolNextTick[j] = inst.poolNextTick[row];
            inst.poolLocked[j] = inst.poolLocked[row];
            inst.poolTrickle[j] = inst.poolTrickle[row];
        }
    }

    /**
     * Spends a move's own cooldown from a hook ({@code Cooldown { Consume }}): what activation does for a
     * move with {@code CooldownAt: Manual}, at the moment its hook decides the cast happened (a swing that
     * found someone), so a whiff costs nothing.
     */
    public static void consume(EffectContext ctx, AbilitySet.Instance inst, int move, float fraction)
    {
        CompiledAbility ab = inst.resolved;
        if (ab == null || move < 0 || move >= ab.moves.length) return;
        applyCooldown(inst, ab.moves[move], move, ctx, fraction);
        if (ctx.set != null) ctx.set.markDirty(AbilitySet.DIRTY_BIND);
    }

    /**
     * Locks a move for at least {@code ticks} from now ({@code Cooldown { Seconds }}): a plain cooldown is
     * never shortened, and a pool is emptied and refills whole when the lock ends.
     */
    public static void lockFor(AbilitySet.Instance inst, CompiledMove move, int m, long ticks, long now)
    {
        if (m < 0 || m >= inst.readyTick.length || ticks <= 0) return;
        int row = move.cooldownRow;
        if (move.charges > 0)
        {
            inst.poolCharges[row] = 0;
            inst.poolLocked[row] = true;
            inst.poolNextTick[row] = Math.max(inst.poolNextTick[row], now + ticks);
            inst.wakeUpkeep();
        }
        else inst.readyTick[row] = Math.max(inst.readyTick[row], now + ticks);
        mirror(inst, row);
    }

    /**
     * Whether an instance is in a cooldown scope ({@code Symbol.COOLING_*}): a label (index = label
     * bit), an ability (index = asset index) or every ability but the running one ({@code self}).
     */
    public static boolean inCooldownScope(AbilitySet.Instance inst, int slot, int self, int scope, int index)
    {
        return switch (scope)
        {
            case Symbol.COOLING_LABEL -> inst.resolved != null && (inst.resolved.labelMask & (1L << index)) != 0L;
            case Symbol.COOLING_ABILITY -> inst.abilityIndex == index;
            case Symbol.COOLING_OTHERS -> slot != self;
            default -> false;
        };
    }

    /** Moves of an instance locked right now: a cooldown still running, or a pool short of charges. */
    public static int lockedMoves(AbilitySet.Instance inst, long now)
    {
        CompiledAbility ab = inst.resolved;
        if (ab == null) return 0;
        int n = 0;
        for (int m = 0; m < ab.moves.length && m < inst.readyTick.length; m++)
        {
            if (inst.readyTick[m] > now || (ab.moves[m].charges > 0 && inst.poolNextTick[m] > now)) n++;
        }
        return n;
    }

    /**
     * Pulls a move's lockout in (or pushes it out) by {@code ticks}: the cooldown, or a pool's next
     * charge. A lockout never moves before now.
     *
     * @return true when the move was locked and so took the change
     */
    public static boolean shiftLockout(AbilitySet.Instance inst, CompiledMove move, int m, long ticks, long now)
    {
        if (m < 0 || m >= inst.readyTick.length) return false;
        if (move.charges > 0)
        {
            if (inst.poolNextTick[m] <= now) return false;
            inst.poolNextTick[m] = Math.max(now, inst.poolNextTick[m] + ticks);
            inst.wakeUpkeep();
            return true;
        }
        if (inst.readyTick[m] <= now) return false;
        inst.readyTick[m] = Math.max(now, inst.readyTick[m] + ticks);
        return true;
    }

    /** Pool recharge: one charge back per cooldown, until full. Called by the tick system. */
    /**
     * An instance with nothing due is still looked at this often: a writer that brings a recharge or a
     * decay closer without {@link AbilitySet.Instance#wakeUpkeep} costs at most this much lateness.
     */
    private static final long UPKEEP_BACKSTOP_TICKS = 20;

    /**
     * Pool recharge and var decay, for the instances that have any due ({@link AbilitySet.Instance#upkeepTick}):
     * an idle caster costs one compare per learned ability. Called by the tick system.
     */
    public static void upkeep(AbilitySet set, long now, int tps)
    {
        for (int i = 0; i < set.count(); i++)
        {
            AbilitySet.Instance inst = set.get(i);
            if (inst.resolved == null || now < inst.upkeepTick) continue;
            long next = Math.min(rechargePools(set, inst, now, tps), decayVars(set, inst, now, tps));
            inst.upkeepTick = Math.min(next, now + UPKEEP_BACKSTOP_TICKS);
        }
    }

    /**
     * One charge back per trickle (the ticks the spend measured, so a cooldown that reads a param or a
     * level keeps trickling), or the whole pool after a lockout. Rows only: group members are mirrored.
     *
     * @return when the next charge is due; MAX_VALUE for none
     */
    private static long rechargePools(AbilitySet set, AbilitySet.Instance inst, long now, int tps)
    {
        CompiledAbility ab = inst.resolved;
        long next = Long.MAX_VALUE;
        for (int m = 0; m < ab.moves.length && m < inst.poolCharges.length; m++)
        {
            CompiledMove move = ab.moves[m];
            if (move.charges <= 0 || move.cooldownRow != m || inst.poolNextTick[m] == 0) continue;
            if (inst.poolNextTick[m] <= now)
            {
                refill(inst, move, m, now);
                mirror(inst, m);
                set.markDirty(AbilitySet.DIRTY_BIND);
            }
            if (inst.poolNextTick[m] > 0) next = Math.min(next, inst.poolNextTick[m]);
        }
        return next;
    }

    /**
     * Banked vars drift back toward their initial value once {@code DecayDelay} has passed since they
     * last changed; rebinds at most every few ticks while anything decays (a When may read the var).
     *
     * @return when a var next has a step to take; MAX_VALUE when every decaying var is home
     */
    private static long decayVars(AbilitySet set, AbilitySet.Instance inst, long now, int tps)
    {
        CompiledAbility ab = inst.resolved;
        if (!ab.vars.anyDecay) return Long.MAX_VALUE;
        if (inst.varTouched.length != inst.vars.length) inst.varTouched = Arrays.copyOf(inst.varTouched, inst.vars.length);
        boolean changed = false;
        long next = Long.MAX_VALUE;
        for (int v = 0; v < inst.vars.length && v < ab.vars.size(); v++)
        {
            float rate = ab.vars.decay[v];
            float target = ab.vars.initial[v], x = inst.vars[v];
            if (rate <= 0f || x == target) continue;
            long starts = inst.varTouched[v] + Math.round(ab.vars.decayDelay[v] * tps);
            if (now < starts)
            {
                next = Math.min(next, starts);
                continue;
            }
            float step = rate / tps;
            inst.vars[v] = x > target ? Math.max(target, x - step) : Math.min(target, x + step);
            changed = true;
            if (inst.vars[v] != target) next = now + 1;
        }
        if (changed && set.nextBindTick > now + 10) set.nextBindTick = now + 10;
        return next;
    }

    /** Touches the lane a chain drives, for the lost-chain watchdog. */
    public static void touch(CastState cast, int chainId, long now)
    {
        for (CastState.Lane lane : cast.lanes)
        {
            if (lane.chainId == chainId && !lane.idle()) lane.lastChainTick = now;
        }
    }
}
