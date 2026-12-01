package me.antir.abilityframework.builtin.ability.npc;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.Ability7Module;
import me.antir.abilityframework.builtin.ability7.asset.A7AbilityAsset;
import me.antir.abilityframework.builtin.ability7.compile.CompiledAbility;
import me.antir.abilityframework.builtin.ability7.compile.CompiledMove;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.component.CastState;
import me.antir.abilityframework.builtin.ability7.core.progression.Progression;
import me.antir.abilityframework.builtin.ability7.expr.DepClass;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.ExprCompiler;
import me.antir.abilityframework.builtin.ability7.expr.ExprException;
import me.antir.abilityframework.builtin.ability7.expr.Scope;
import me.antir.abilityframework.builtin.ability7.expr.Scopes;
import me.antir.abilityframework.builtin.ability7.expr.Symbol;
import me.antir.abilityframework.builtin.ability7.runtime.A7World;
import me.antir.abilityframework.builtin.ability7.runtime.Bake;
import me.antir.abilityframework.builtin.ability7.runtime.Casts;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.EndReason;

import javax.annotation.Nullable;

/**
 * The Ability7 half of the NPC vocabulary. {@code CastAbility}, {@code AbilityReady}, {@code GrantAbilities},
 * {@code AbilityActivity}, {@code AbilityKnown}, {@code AbilityCooldown} and {@code StopAbility} keep their
 * names and route here when the id names an Ability7 asset, so one role or CAE can carry both generations.
 *
 * <ul>
 * <li>Readiness is {@link Casts#canCast}, the same probe the A7 binder and HUD use, plus the move's
 *     {@code When} less its input modifiers (an orb in hand, a stance, a level).</li>
 * <li>A press is a server-driver press. A charge stays in its Charge phase until it is released, so an
 *     NPC hold needs no per-tick refresh here, unlike gen-4's {@code heldTick}.</li>
 * <li>Gen-4-only reads (program tags, phases, stances, flags, values) do not exist on Ability7 and answer
 *     as "not running" for an A7 id.</li>
 * <li>Every entry point is a no-op when the Ability7 module is not running.</li>
 * </ul>
 */
public final class NpcAbility7
{
    /** {@link #press} result when nothing started. */
    public static final int NO_LANE = -1;

    private NpcAbility7() {}

    // ======================== ROUTING ========================
    public static boolean running() {
        return Ability7Module.get() != null && Ability7.abilitySetType() != null;
    }

    /** Whether an id names an Ability7 ability. */
    public static boolean owns(@Nullable String abilityId)
    {
        if (abilityId == null || abilityId.isEmpty() || !running()) return false;
        try
        {
            int index = A7AbilityAsset.getAssetMap().getIndex(abilityId);
            return index >= 0 && index != Integer.MIN_VALUE;
        }
        catch (Throwable ignored)
        {
            // Asset store not loaded yet: nothing is an A7 ability.
            return false;
        }
    }

    // ======================== LEARNING ========================
    /** Learns without equipping (a press addresses the set, not the loadout) and bypasses the Unlock. */
    public static boolean learn(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                String abilityId, int level)
    {
        return Progression.learn(store, access, ref, abilityId, Math.max(1, level), false, null) >= 0;
    }

    /** 0 when not learned. */
    public static int levelOf(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId)
    {
        AbilitySet set = Progression.currentSet(store, access, ref);
        int slot = set != null ? set.slotOf(abilityId) : -1;
        return slot >= 0 ? set.get(slot).level : 0;
    }

    // ======================== READINESS ========================
    public static boolean isReady(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                  String abilityId, @Nullable String move)
    {
        if (ref == null || !ref.isValid()) return false;
        AbilitySet set = Progression.currentSet(store, access, ref);
        if (set == null) return false;
        Bake.bake(set);
        int slot = set.slotOf(abilityId);
        int moveIndex = moveIndex(set, slot, move);
        if (moveIndex < 0) return false;
        CastState cast = access.getComponent(ref, Ability7.castStateType());
        return Casts.canCast(store, access, ref, set, cast, slot, moveIndex) == Casts.Refusal.NONE
            && whenHolds(store, access, ref, set, slot, set.get(slot).resolved.moves[moveIndex]);
    }

    /**
     * A move's {@code When} without its input-modifier atoms ({@code Sneaking} and kin). The binder reads
     * {@code When} to pick which move a key means and {@link Casts#canCast} never reads it, so a press by
     * index skipped it entirely: an NPC saw Launch as ready with no orb in hand. A press by name needs no
     * modifier to pick the move, so only the state the move needs (an orb held, a stance, a level) is asked.
     */
    private static boolean whenHolds(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                     AbilitySet set, int slot, CompiledMove move)
    {
        if (move.when == null || move.whenExprs == null) return true;
        A7World world = store.getResource(Ability7.worldType());
        EffectContext ctx = world.acquire().castFrame(store, access, ref, set, slot, move, null, -1);
        try
        {
            for (int a = 0; a < move.whenExprs.length; a++)
            {
                if (move.whenTiers[a] != 0 && !move.whenExprs[a].test(ctx)) return false;
            }
            return true;
        }
        finally
        {
            world.release(ctx);
        }
    }

    // ======================== CHECKS ========================
    /**
     * Compiles a condition in an ability's own scope (its params and vars, then the built-ins), the way a
     * move's {@code When} is compiled. Null when the ability is not resolved.
     *
     * @throws ExprException when the text does not compile
     */
    @Nullable
    public static Expr compileCheck(String abilityId, String text)
    {
        CompiledAbility ab = Ability7.definitions().ability(abilityId);
        if (ab == null) return null;
        Scope scope = Scopes.slots(ab.paramSlots, Symbol.K_PARAM, DepClass.BAKE)
            .then(Scopes.slots(ab.varSlots, Symbol.K_VAR, DepClass.LIVE))
            .then(Ability7.definitions().builtins());
        return ExprCompiler.compile(text, scope);
    }

    /** Evaluates a {@link #compileCheck} result in a frame on the learned ability. False when it is not learned. */
    public static boolean check(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                String abilityId, Expr expr)
    {
        if (ref == null || !ref.isValid()) return false;
        AbilitySet set = Progression.currentSet(store, access, ref);
        if (set == null) return false;
        Bake.bake(set);
        int slot = set.slotOf(abilityId);
        if (slot < 0 || set.get(slot).resolved == null) return false;
        A7World world = store.getResource(Ability7.worldType());
        EffectContext ctx = world.acquire().castFrame(store, access, ref, set, slot, null, null, -1);
        try
        {
            return expr.test(ctx);
        }
        finally
        {
            world.release(ctx);
        }
    }

    /** Charging or active on either lane. A Recover is winding down and does not count. */
    public static boolean isBusy(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref)
    {
        if (ref == null || !ref.isValid() || !running()) return false;
        CastState cast = access.getComponent(ref, Ability7.castStateType());
        if (cast == null) return false;
        for (CastState.Lane lane : cast.lanes)
        {
            if (lane.phase == CastState.CHARGE || lane.phase == CastState.ACTIVE) return true;
        }
        return false;
    }

    /** Whether a cast of this ability (or of any, when null) is on a lane. */
    public static boolean isRunning(Store<EntityStore> store, ComponentAccessor<EntityStore> access,
                                    @Nullable Ref<EntityStore> ref, @Nullable String abilityId)
    {
        return runningSlot(store, access, ref, abilityId) >= 0;
    }

    /** Seconds until the move (move 0 when null) can be pressed again; 0 when ready or unknown. */
    public static double cooldownSeconds(Store<EntityStore> store, ComponentAccessor<EntityStore> access,
                                         Ref<EntityStore> ref, String abilityId, @Nullable String move)
    {
        AbilitySet set = Progression.currentSet(store, access, ref);
        if (set == null) return 0.0;
        int slot = set.slotOf(abilityId);
        int moveIndex = moveIndex(set, slot, move);
        if (moveIndex < 0) return 0.0;
        AbilitySet.Instance inst = set.get(slot);
        if (moveIndex >= inst.readyTick.length) return 0.0;
        long now = store.getExternalData().getWorld().getTick();
        int tps = Math.max(1, store.getExternalData().getWorld().getTps());
        long until = inst.readyTick[moveIndex];
        // A pool spent dry waits on its next charge (or its lockout); one with charges left only on its Between.
        if (inst.resolved != null && inst.resolved.moves[moveIndex].charges > 0 && inst.poolCharges[moveIndex] <= 0)
            until = Math.max(until, inst.poolNextTick[moveIndex]);
        return Math.max(0L, until - now) / (double) tps;
    }

    // ======================== PRESSING ========================
    /**
     * Presses a move as the server driver.
     *
     * @return the lane the cast runs on, or {@link #NO_LANE} when refused
     */
    public static int press(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                            String abilityId, @Nullable String move)
    {
        AbilitySet set = Progression.currentSet(store, access, ref);
        if (set == null) return NO_LANE;
        Bake.bake(set);
        int slot = set.slotOf(abilityId);
        int moveIndex = moveIndex(set, slot, move);
        if (moveIndex < 0) return NO_LANE;
        if (!whenHolds(store, access, ref, set, slot, set.get(slot).resolved.moves[moveIndex])) return NO_LANE;
        if (Casts.press(store, access, ref, slot, moveIndex, CastState.DRIVER_SERVER, -1) != Casts.Refusal.NONE) return NO_LANE;
        return set.get(slot).resolved.moves[moveIndex].lane;
    }

    /** The cast id now on a lane, so a hold can tell its own cast from a later one. */
    public static int castIdOn(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, int lane)
    {
        CastState cast = access.getComponent(ref, Ability7.castStateType());
        return cast != null && lane >= 0 && lane < CastState.LANES ? cast.lane(lane).castId : 0;
    }

    /** Whether the cast a hold started is still charging or active. */
    public static boolean holding(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, int lane, int castId)
    {
        CastState cast = access.getComponent(ref, Ability7.castStateType());
        if (cast == null || lane < 0 || lane >= CastState.LANES) return false;
        CastState.Lane l = cast.lane(lane);
        return l.castId == castId && (l.phase == CastState.CHARGE || l.phase == CastState.ACTIVE);
    }

    public static boolean charging(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, int lane)
    {
        CastState cast = access.getComponent(ref, Ability7.castStateType());
        return cast != null && lane >= 0 && lane < CastState.LANES && cast.lane(lane).phase == CastState.CHARGE;
    }

    /** Lets go of the key: fires a charge, or ends a held or toggled Active phase. */
    public static void release(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, int lane)
    {
        CastState cast = access.getComponent(ref, Ability7.castStateType());
        if (cast == null || lane < 0 || lane >= CastState.LANES) return;
        if (cast.lane(lane).phase == CastState.ACTIVE) Casts.stop(store, access, ref, lane);
        else Casts.release(store, access, ref, lane, -1);
    }

    public static void cancel(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, int lane)
    {
        if (lane >= 0 && lane < CastState.LANES) Casts.cancel(store, access, ref, lane);
    }

    /** Ends whatever this ability (or any, when null) has running. @return true when something was ended */
    public static boolean interrupt(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                    @Nullable String abilityId)
    {
        int slot = runningSlot(store, access, ref, abilityId);
        if (slot < 0) return false;
        Casts.endAbility(store, access, ref, slot, EndReason.Interrupted);
        return true;
    }

    // ======================== HELPERS ========================
    private static int moveIndex(AbilitySet set, int slot, @Nullable String move)
    {
        if (slot < 0 || slot >= set.count()) return -1;
        CompiledAbility ab = set.get(slot).resolved;
        if (ab == null) return -1;
        if (move == null || move.isEmpty()) return ab.moves.length > 0 ? 0 : -1;
        return ab.moveIndex(move);
    }

    private static int runningSlot(Store<EntityStore> store, ComponentAccessor<EntityStore> access,
                                   @Nullable Ref<EntityStore> ref, @Nullable String abilityId)
    {
        if (ref == null || !ref.isValid() || !running()) return -1;
        CastState cast = access.getComponent(ref, Ability7.castStateType());
        AbilitySet set = cast != null ? Progression.currentSet(store, access, ref) : null;
        if (set == null) return -1;
        int wanted = abilityId != null && !abilityId.isEmpty() ? set.slotOf(abilityId) : -1;
        if (abilityId != null && !abilityId.isEmpty() && wanted < 0) return -1;
        for (CastState.Lane lane : cast.lanes)
        {
            if (lane.phase == CastState.IDLE || lane.slot < 0) continue;
            if (wanted < 0 || lane.slot == wanted) return lane.slot;
        }
        return -1;
    }
}
