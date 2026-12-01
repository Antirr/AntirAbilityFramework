package me.antir.abilityframework.builtin.ability3.npc;

import com.hypixel.hytale.builtin.npccombatactionevaluator.evaluator.CombatActionEvaluator;
import com.hypixel.hytale.builtin.npccombatactionevaluator.evaluator.combatactions.CombatActionOption;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.component.runtime.Runners;
import me.antir.abilityframework.builtin.ability3.data.asset.AbilityAsset;
import me.antir.abilityframework.builtin.ability3.core.AbilityActivator;
import me.antir.abilityframework.builtin.ability3.core.dispatch.SlotRegistry;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.component.runtime.CastState;
import me.antir.abilityframework.builtin.ability3.core.cast.Cast;
import me.antir.abilityframework.builtin.ability3.core.cast.CastQueries;
import me.antir.abilityframework.builtin.ability3.core.cast.LaneOps;
import me.antir.abilityframework.builtin.ability3.core.runner.Runner;
import me.antir.abilityframework.builtin.ability3.core.runner.RunnerOps;

import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * NPC/AI integration seam for the ability runtime: registers the role-instruction
 * vocabulary (sensors + actions) with the engine NPC plugin and the combat-action /
 * utility-condition types with the CombatActionEvaluator registries, and hosts the
 * shared readiness/channel queries all of them use. Everything funnels casts through
 * {@link NpcAbilityIntent} + {@link NpcAbilityIntentSystem} — the same one-core cast
 * path players use, on the deferred command-buffer lane.
 *
 * <p>Registration is best-effort (mirrors how other plugins guard NPC integration):
 * without the engine NPC plugins the framework still loads, just without NPC casting.
 */
public final class NpcAbilities
{
    private static final Logger LOGGER = Logger.getLogger("AAF-NpcAbilities");

    private NpcAbilities() {}

    /**
     * RETIRED. The NPC vocabulary now belongs to gen-4.
     *
     * <p>Both registries this used are keyed by NAME and global: {@code NPCPlugin}'s core components
     * and the evaluator's {@code Condition} / {@code CombatActionOption} codecs each hold exactly one
     * {@code CastAbility}, one {@code AbilityReady}, and so on. Two generations cannot both own those
     * spellings, and the winner would be whichever plugin happened to register second — which is not a
     * property any asset should depend on.
     *
     * <p>So the names moved to {@code builtin.ability.npc.NpcAbilities}, which reaches them through the
     * gates a gen-4 cast actually runs. This method is kept as a no-op rather than deleted so that a
     * host still calling it links; the classes beside it are kept for the same reason, and because the
     * queries in this class are still what the ability3 runtime reads.
     *
     * <p><b>NPC assets written against ability3 need porting.</b> The option and condition types keep
     * their spellings, but their fields changed with the runtime underneath them — {@code Move} became
     * a fallback for {@code Input}, {@code AbilityChanneling} folded into {@code AbilityActivity}, and
     * charged casts hold a real button instead of posting a number.
     */
    public static void bootstrap()
    {
        LOGGER.log(Level.FINE, "ability3 NPC registration is retired; the gen-4 module owns the"
            + " CastAbility/AbilityReady vocabulary");
    }

    /**
     * Whether a cast request for the ability (or one authored move of it) would pass the
     * universal gates right now: learned/castable (unless {@code forced}), no active
     * charge session, the lane not hard-blocked, and the relevant cooldown pool holding
     * a charge. Advisory mirror of the activation prechecks for AI scoring —
     * calculator-form cooldowns read at their base value; the real cast re-validates.
     */
    public static boolean isReady(Store<EntityStore> store, Ref<EntityStore> entity, String abilityId, boolean forced)
    {
        return readinessReason(store, entity, abilityId, "", forced) == null;
    }

    public static boolean isReady(Store<EntityStore> store, Ref<EntityStore> entity, String abilityId, String moveName, boolean forced)
    {
        return readinessReason(store, entity, abilityId, moveName, forced) == null;
    }

    /**
     * The move an input slot would cast for this entity RIGHT NOW, or null when nothing on
     * the slot resolves — the AI-side read of the same bind dispatch a player press walks
     * (slot overrides, variant bits, unlock state).
     *
     * <p>The reason the CAE needs this at all: an ability that rewrites its own slot has no
     * single answer to "what does this cast". A domain's Use slot means Summon before the
     * dome is up and Unsummon after, so both "can I cast it" and "which half am I scoring"
     * have to be asked of the slot rather than of a hard-coded move name.
     */
    public static AbilityProgram.Move slotMove(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                               Ref<EntityStore> entity, String abilityId, String slotName)
    {
        if (slotName == null || slotName.isEmpty()) return null;
        AbilityProgram program = AbilityDefinitions.programFor(store, entity, abilityId);
        if (program == null) return null;
        int slot = AbilityBooks.slotOf(store, entity, abilityId);
        if (slot < 0) return null;
        int move = AbilityActivator.resolveMoveAtOrdinal(store, commandBuffer, entity, program, slot,
            SlotRegistry.id(slotName));
        return move >= 0 ? program.moves[move] : null;
    }

    /**
     * The gate an AI cast of the ability/move would currently fail, or null when it
     * would pass — the debuggable form of {@link #isReady} (inspect commands print it).
     */
    public static String readinessReason(Store<EntityStore> store, Ref<EntityStore> entity,
                                         String abilityId, String moveName, boolean forced)
    {
        AbilityProgram program = AbilityDefinitions.programFor(store, entity, abilityId);
        if (program == null) return "unknown ability (missing or failed to link)";

        int slot = AbilityBooks.slotOf(store, entity, abilityId);
        if (!forced)
        {
            if (slot < 0) return "not learned";
            if (AbilityBooks.isLocked(store, entity, abilityId, program))
                return "locked by " + String.join(", ", AbilityBooks.lockSourcesFor(store, entity, abilityId, program));
            if (!AbilityBooks.isCastable(store, entity, abilityId, program))
                return "disabled by the player toggle, or unlock-locked";
        }

        NpcAbilityIntent intent = store.getComponent(entity, NpcAbilityIntent.getComponentType());
        if (intent != null && intent.isActive()) return "charge session in flight";

        int level = slot >= 0 ? AbilityBooks.level(store, entity, abilityId, program) : 1;
        AbilityProgram.Move move;
        if (moveName != null && !moveName.isEmpty())
        {
            move = program.move(moveName);
            if (move == null) return "unknown move '" + moveName + "'";
        }
        else
        {
            if (program.timeline.length == 0) return "no castable timeline";
            move = program.timeline[0];
        }

        if (move.suspends(level)
            && LaneOps.check(store.getComponent(entity, CastState.getComponentType()),
                store.getComponent(entity, Runners.getComponentType()),
                move.lane, move.band, move.lanePolicy) == RunnerOps.START_REJECTED)
            return "lane busy";

        if (slot >= 0)
        {
            World world = store.getExternalData().getWorld();
            long tick = world.getTick();
            if (move.synthetic)
            {
                int maxCharges = AbilityProgram.chargesAt(program.maxChargesScaled, program.maxCharges, level);
                float cooldownSeconds = program.cooldownSeconds != null ? program.cooldownSeconds.get(level) : 0.0f;
                long cooldownTicks = Math.max(0, Math.round(cooldownSeconds * world.getTps()));
                AbilityBooks.refillCharges(store, entity, abilityId, tick, cooldownTicks, world.getTps());
                if (!AbilityBooks.hasCharge(store, entity, abilityId, maxCharges)
                    || AbilityBooks.spendGateClosed(store, entity, abilityId, tick)) return "on cooldown";
            }
            else
            {
                int maxCharges = AbilityProgram.chargesAt(move.maxChargesScaled, move.maxCharges, level);
                float cooldownSeconds = move.cooldownSeconds != null ? move.cooldownSeconds.get(level) : 0.0f;
                long cooldownTicks = Math.max(0, Math.round(cooldownSeconds * world.getTps()));
                if (!AbilityBooks.isMoveReady(store, entity, abilityId, move.index, tick, cooldownTicks, maxCharges))
                    return "move on cooldown";
            }
        }
        return null;
    }

    /** {@link #activityMatches} phase bit: a pre-cast charge session or windup-phase runner. */
    public static final int PHASE_CHARGING = 1;
    /** {@link #activityMatches} phase bit: a sustaining channel. */
    public static final int PHASE_CHANNELING = 2;
    /** {@link #activityMatches} phase bit: any live runner of the ability, whatever its phase. */
    public static final int PHASE_ACTIVE = 4;

    /** Parses an authored phase name ("Charging"/"Channeling"/"Active"/"Any") into a phase mask. */
    public static int phaseMaskOf(String phase)
    {
        if (phase == null || phase.isEmpty()) return PHASE_CHARGING | PHASE_CHANNELING | PHASE_ACTIVE;
        if (phase.equalsIgnoreCase("Charging")) return PHASE_CHARGING;
        if (phase.equalsIgnoreCase("Channeling")) return PHASE_CHANNELING;
        if (phase.equalsIgnoreCase("Active")) return PHASE_ACTIVE;
        return PHASE_CHARGING | PHASE_CHANNELING | PHASE_ACTIVE;
    }

    /**
     * Whether the entity is currently doing something with a matching ability: charging
     * it (NPC charge session, or a windup-phase runner — a player mid-input-hold is a
     * client concern and never visible here), channeling it, or — with
     * {@link #PHASE_ACTIVE} — running it at all. Match by exact id, by interned tag
     * index ({@code -1} = no tag filter), or neither (any ability). This is the shared
     * read behind the {@code AbilityActivity} sensor/condition, and works identically
     * for players and NPCs since both cast through runners.
     */
    public static boolean activityMatches(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity,
                                          String abilityId, int tagIndex, int phaseMask)
    {
        boolean idFilter = abilityId != null && !abilityId.isEmpty();
        boolean anyAbility = !idFilter && tagIndex < 0;
        if ((phaseMask & PHASE_CHARGING) != 0)
        {
            NpcAbilityIntent intent = accessor.getComponent(entity, NpcAbilityIntent.getComponentType());
            if (intent != null && intent.isCharging()
                && (anyAbility
                    || (idFilter && abilityId.equalsIgnoreCase(intent.abilityId))
                    || (tagIndex >= 0 && AbilityAsset.tagSetOf(intent.abilityId).contains(tagIndex))))
                return true;
        }
        CastState casts = accessor.getComponent(entity, CastState.getComponentType());
        if (casts != null)
        {
            for (int i = 0; i < casts.count(); i++)
            {
                Cast cast = casts.at(i);
                if (cast.isEnding() || cast.program == null) continue;
                if (!anyAbility && !matches(cast.program, abilityId, idFilter, tagIndex)) continue;
                if ((phaseMask & PHASE_ACTIVE) != 0) return true;
                if ((phaseMask & PHASE_CHANNELING) != 0 && cast.isChanneling()) return true;
                if ((phaseMask & PHASE_CHARGING) != 0 && cast.isWindingUp()) return true;
            }
        }
        Runners runners = accessor.getComponent(entity, Runners.getComponentType());
        if (runners == null) return false;
        for (int i = 0; i < runners.count(); i++)
        {
            Runner runner = runners.at(i);
            if (runner.isEnding() || runner.program == null) continue;
            if (!anyAbility && !matches(runner.program, abilityId, idFilter, tagIndex)) continue;
            if ((phaseMask & PHASE_ACTIVE) != 0) return true;
            if ((phaseMask & PHASE_CHANNELING) != 0 && runner.kind == Runner.KIND_CHANNEL) return true;
            if ((phaseMask & PHASE_CHARGING) != 0 && runner.kind == Runner.KIND_WINDUP) return true;
        }
        return false;
    }

    private static boolean matches(AbilityProgram program, String abilityId, boolean idFilter, int tagIndex)
    {
        return (idFilter && program.id.equalsIgnoreCase(abilityId))
            || (tagIndex >= 0 && program.tagSet.contains(tagIndex));
    }

    /** Whether anything channel-shaped is sustaining; empty id matches any ability. */
    public static boolean isChanneling(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity, String abilityId)
    {
        boolean any = abilityId == null || abilityId.isEmpty();
        if (any) return CastQueries.isChanneling(accessor, entity);
        CastState casts = accessor.getComponent(entity, CastState.getComponentType());
        if (casts != null)
        {
            for (int i = 0; i < casts.count(); i++)
            {
                Cast cast = casts.at(i);
                if (cast.isEnding() || cast.program == null || !cast.program.id.equalsIgnoreCase(abilityId)) continue;
                if (cast.isChanneling()) return true;
            }
        }
        Runners runners = accessor.getComponent(entity, Runners.getComponentType());
        if (runners == null) return false;
        for (int i = 0; i < runners.count(); i++)
        {
            Runner runner = runners.at(i);
            if (runner.isEnding() || runner.program == null || !runner.program.id.equalsIgnoreCase(abilityId)) continue;
            if (runner.kind == Runner.KIND_CHANNEL) return true;
        }
        return false;
    }

    /**
     * Completes matching channel-shaped work next tick (Execute still runs — same semantics as
     * the input-release door); empty id ends every channel.
     */
    public static void endChannels(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity, String abilityId, long tick)
    {
        boolean any = abilityId == null || abilityId.isEmpty();
        CastState casts = accessor.getComponent(entity, CastState.getComponentType());
        if (casts != null)
        {
            for (int i = 0; i < casts.count(); i++)
            {
                Cast cast = casts.at(i);
                if (cast.isEnding() || cast.program == null) continue;
                if (!any && !cast.program.id.equalsIgnoreCase(abilityId)) continue;
                if (cast.isChanneling()) cast.endTick = tick;
            }
        }
        Runners runners = accessor.getComponent(entity, Runners.getComponentType());
        if (runners == null) return;
        for (int i = 0; i < runners.count(); i++)
        {
            Runner runner = runners.at(i);
            if (runner.isEnding() || runner.program == null) continue;
            if (!any && !runner.program.id.equalsIgnoreCase(abilityId)) continue;
            if (runner.kind == Runner.KIND_CHANNEL) runner.endTick = tick;
        }
    }

    /**
     * Completes the CAE's pending combat action for this entity, if the evaluator is
     * present and mid-action — used when a TIMED charge session fires (or dies) so the
     * evaluator moves on instead of waiting for its failure timeout.
     */
    public static void completeCaePending(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity)
    {
        try
        {
            CombatActionEvaluator evaluator = accessor.getComponent(entity, CombatActionEvaluator.getComponentType());
            if (evaluator != null && evaluator.getCurrentAction() != null)
            {
                evaluator.completeCurrentAction(accessor, true, true);
                evaluator.clearTimeout();
            }
        }
        catch (Throwable ignored)
        {
            // CAE plugin absent: nothing to complete.
        }
    }

    /**
     * Slack added to a Self-target charge to get its watchdog deadline
     * ({@link NpcAbilityIntent#caeDeadlineSeconds}). The deadline scales with the windup rather
     * than capping it, so an ability charged for thirty seconds simply gets a thirty-one-and-a-
     * half second lease — there is no upper bound on how long an NPC may legitimately wind up.
     */
    public static final float CAE_DEADLINE_GRACE_SECONDS = 1.5f;

    /**
     * The watchdog for a combat action nothing is going to finish.
     *
     * <p>{@code CastAbility} leaves a Self-target charge as the evaluator's CURRENT action on
     * purpose — the NPC visibly winds up instead of swinging — and arms
     * {@code evaluator.setTimeout(charge + 1s)} as the failure net. That net does not exist:
     * the engine's {@code CombatActionEvaluatorSystems.EvaluatorTick} returns the moment it
     * sees a Self-target current action, BEFORE it ever calls {@code hasTimedOut(dt)}, so the
     * timer is never decremented for exactly the shape that relies on it. The only thing that
     * frees a Self action is {@link #completeCaePending} from the intent firing; if that
     * session is lost (mailbox cleared, replaced or dropped with the component on a reload),
     * the evaluator holds that action for the rest of the entity's life and the NPC stands in
     * combat picking nothing — chasing, staring, never attacking.
     *
     * <p>Two things call this, both from {@link NpcAbilityIntentSystem}: the session was
     * cancelled or replaced without firing ({@link NpcAbilityIntent#caeOrphaned} — instant,
     * because that action is provably dead the moment its session is taken away), or the
     * session simply vanished and {@link NpcAbilityIntent#caeDeadlineSeconds} ran out. Either
     * way the fix is the same: force the action through and let the evaluator pick again.
     *
     * <p>Only Self-target actions are ever broken. Everything else the engine already times
     * out on its own, and every other AAF combat action completes inside its own
     * {@code execute}, so there is nothing else that could legitimately be sitting here.
     *
     * @return true when a stalled action was force-completed
     */
    public static boolean breakStalledSelfAction(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity)
    {
        try
        {
            CombatActionEvaluator evaluator = accessor.getComponent(entity, CombatActionEvaluator.getComponentType());
            if (evaluator == null) return false;
            CombatActionEvaluator.CombatOptionHolder holder = evaluator.getCurrentAction();
            if (holder == null) return false;
            CombatActionOption option = holder.getOption();
            if (option == null || option.getActionTarget() != CombatActionOption.Target.Self) return false;
            evaluator.completeCurrentAction(accessor, true, true);
            evaluator.clearTimeout();
            LOGGER.log(Level.FINE, "Broke a stalled Self-target combat action on {0}", entity);
            return true;
        }
        catch (Throwable ignored)
        {
            // CAE plugin absent: nothing to break.
            return false;
        }
    }
}
