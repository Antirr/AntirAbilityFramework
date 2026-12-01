package me.antir.abilityframework.builtin.ability.npc;

import com.hypixel.hytale.builtin.npccombatactionevaluator.evaluator.CombatActionEvaluator;
import com.hypixel.hytale.builtin.npccombatactionevaluator.evaluator.combatactions.CombatActionOption;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.NPCPlugin;
import com.hypixel.hytale.server.npc.decisionmaker.core.conditions.base.Condition;
import com.hypixel.hytale.server.npc.role.support.CombatSupport;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.api.events.CastRequest;
import me.antir.abilityframework.builtin.ability.components.AbilityStorageComponent;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.data.LearnedAbility;
import me.antir.abilityframework.builtin.ability.data.cast.Inputs;
import me.antir.abilityframework.builtin.ability.data.cast.MoveStates;
import me.antir.abilityframework.builtin.ability.data.program.AbilityStates;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityPrograms;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.builtin.ability.npc.cae.AbilityActivityCondition;
import me.antir.abilityframework.builtin.ability.npc.cae.AbilityChargingCondition;
import me.antir.abilityframework.builtin.ability.npc.cae.AbilityCooldownCondition;
import me.antir.abilityframework.builtin.ability.npc.cae.AbilityFlagCondition;
import me.antir.abilityframework.builtin.ability.npc.cae.AbilityKnownCondition;
import me.antir.abilityframework.builtin.ability.npc.cae.AbilityReadyCondition;
import me.antir.abilityframework.builtin.ability.npc.cae.AbilityStateCondition;
import me.antir.abilityframework.builtin.ability.npc.cae.AbilityValueCondition;
import me.antir.abilityframework.builtin.ability.npc.cae.AttributeValueCondition;
import me.antir.abilityframework.builtin.ability.npc.cae.CastAbilityCombatAction;
import me.antir.abilityframework.builtin.ability.npc.cae.CombatPhaseCondition;
import me.antir.abilityframework.builtin.ability.npc.cae.AbilityCheckCondition;
import me.antir.abilityframework.builtin.ability.npc.cae.CombatTimeCondition;
import me.antir.abilityframework.builtin.ability.npc.cae.ConstructActiveCondition;
import me.antir.abilityframework.builtin.ability.npc.cae.InsideAreaCondition;
import me.antir.abilityframework.builtin.ability.npc.cae.MarkedCondition;
import me.antir.abilityframework.builtin.ability.npc.cae.ReleaseAbilityCombatAction;
import me.antir.abilityframework.builtin.ability.npc.cae.SetAbilityStateCombatAction;
import me.antir.abilityframework.builtin.ability.npc.cae.StopAbilityCombatAction;
import me.antir.abilityframework.builtin.ability.npc.cae.TargetPowerRatioCondition;
import me.antir.abilityframework.builtin.ability.npc.power.PowerRatings;
import me.antir.abilityframework.builtin.ability.npc.role.BuilderActionCastAbility;
import me.antir.abilityframework.builtin.ability.npc.role.BuilderActionEquipAbilities;
import me.antir.abilityframework.builtin.ability.npc.role.BuilderActionGrantAbilities;
import me.antir.abilityframework.builtin.ability.npc.role.BuilderActionGrantMods;
import me.antir.abilityframework.builtin.ability.npc.role.BuilderActionReleaseAbility;
import me.antir.abilityframework.builtin.ability.npc.role.BuilderActionSetAbilityState;
import me.antir.abilityframework.builtin.ability.npc.role.BuilderActionSetCombatPhase;
import me.antir.abilityframework.builtin.ability.npc.role.BuilderSensorCombatPhase;
import me.antir.abilityframework.builtin.ability.npc.role.BuilderActionStopAbility;
import me.antir.abilityframework.builtin.ability.npc.role.BuilderActionUnlockMoves;
import me.antir.abilityframework.builtin.ability.npc.role.BuilderSensorAbilityActivity;
import me.antir.abilityframework.builtin.ability.npc.role.BuilderSensorAbilityCharging;
import me.antir.abilityframework.builtin.ability.npc.role.BuilderSensorAbilityFlag;
import me.antir.abilityframework.builtin.ability.npc.role.BuilderSensorAbilityReady;
import me.antir.abilityframework.builtin.ability.npc.role.BuilderSensorAbilityState;
import me.antir.abilityframework.builtin.ability.npc.role.BuilderSensorConstructActive;
import me.antir.abilityframework.builtin.ability.npc.role.BuilderSensorInsideArea;
import me.antir.abilityframework.builtin.ability.npc.role.BuilderSensorMarked;

import javax.annotation.Nullable;

/**
 * The NPC/AI entry point to the ability runtime. Registers the role sensors/actions (NPC plugin) and
 * CAE combat actions/conditions, and hosts the reads they share so a sensor and a condition never
 * disagree.
 *
 * <ul>
 * <li>Readiness is a real {@link CastRequest} dispatched as a {@link CastRequest.Purpose#PROBE}
 *     (built by {@link #request}, same as the cast), so every gate, including host-added ones, answers
 *     the AI exactly as it answers the cast.</li>
 * <li>Registration is best-effort: without the NPC plugins the framework loads without NPC casting.</li>
 * </ul>
 */
public final class NpcAbilities
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    public static final String SOURCE = "AI";

    private NpcAbilities() {}

    // ======================== REGISTRATION ========================
    /** Call once at plugin setup. */
    public static void bootstrap()
    {
        PowerRatings.registerDefaults();

        try
        {
            NPCPlugin.get()
                .registerCoreComponentType("CastAbility", BuilderActionCastAbility::new)
                .registerCoreComponentType("ReleaseAbility", BuilderActionReleaseAbility::new)
                .registerCoreComponentType("StopAbility", BuilderActionStopAbility::new)
                .registerCoreComponentType("GrantAbilities", BuilderActionGrantAbilities::new)
                .registerCoreComponentType("EquipAbilities", BuilderActionEquipAbilities::new)
                .registerCoreComponentType("UnlockMoves", BuilderActionUnlockMoves::new)
                .registerCoreComponentType("GrantMods", BuilderActionGrantMods::new)
                .registerCoreComponentType("SetAbilityState", BuilderActionSetAbilityState::new)
                .registerCoreComponentType("AbilityReady", BuilderSensorAbilityReady::new)
                .registerCoreComponentType("AbilityActivity", BuilderSensorAbilityActivity::new)
                .registerCoreComponentType("AbilityCharging", BuilderSensorAbilityCharging::new)
                .registerCoreComponentType("AbilityState", BuilderSensorAbilityState::new)
                .registerCoreComponentType("AbilityFlag", BuilderSensorAbilityFlag::new)
                .registerCoreComponentType("Marked", BuilderSensorMarked::new)
                .registerCoreComponentType("ConstructActive", BuilderSensorConstructActive::new)
                .registerCoreComponentType("InsideArea", BuilderSensorInsideArea::new)
                .registerCoreComponentType("SetCombatPhase", BuilderActionSetCombatPhase::new)
                .registerCoreComponentType("CombatPhase", BuilderSensorCombatPhase::new);
        }
        catch (Throwable t)
        {
            LOGGER.atWarning().withCause(t).log("ability: NPCPlugin unavailable — role sensors and"
                + " actions were not registered");
        }

        try
        {
            CombatActionOption.CODEC.register("CastAbility", CastAbilityCombatAction.class, CastAbilityCombatAction.CODEC);
            CombatActionOption.CODEC.register("ReleaseAbility", ReleaseAbilityCombatAction.class, ReleaseAbilityCombatAction.CODEC);
            CombatActionOption.CODEC.register("StopAbility", StopAbilityCombatAction.class, StopAbilityCombatAction.CODEC);
            CombatActionOption.CODEC.register("SetAbilityState", SetAbilityStateCombatAction.class, SetAbilityStateCombatAction.CODEC);

            Condition.CODEC.register("AbilityReady", AbilityReadyCondition.class, AbilityReadyCondition.CODEC);
            Condition.CODEC.register("AbilityKnown", AbilityKnownCondition.class, AbilityKnownCondition.CODEC);
            Condition.CODEC.register("AbilityActivity", AbilityActivityCondition.class, AbilityActivityCondition.CODEC);
            Condition.CODEC.register("AbilityCharging", AbilityChargingCondition.class, AbilityChargingCondition.CODEC);
            Condition.CODEC.register("AbilityState", AbilityStateCondition.class, AbilityStateCondition.CODEC);
            Condition.CODEC.register("AbilityCooldown", AbilityCooldownCondition.class, AbilityCooldownCondition.CODEC);
            Condition.CODEC.register("AbilityFlag", AbilityFlagCondition.class, AbilityFlagCondition.CODEC);
            Condition.CODEC.register("AbilityValue", AbilityValueCondition.class, AbilityValueCondition.CODEC);
            Condition.CODEC.register("AttributeValue", AttributeValueCondition.class, AttributeValueCondition.CODEC);
            Condition.CODEC.register("Marked", MarkedCondition.class, MarkedCondition.CODEC);
            Condition.CODEC.register("ConstructActive", ConstructActiveCondition.class, ConstructActiveCondition.CODEC);
            Condition.CODEC.register("InsideArea", InsideAreaCondition.class, InsideAreaCondition.CODEC);
            Condition.CODEC.register("CombatTime", CombatTimeCondition.class, CombatTimeCondition.CODEC);
            Condition.CODEC.register("TargetPowerRatio", TargetPowerRatioCondition.class, TargetPowerRatioCondition.CODEC);
            Condition.CODEC.register("CombatPhase", CombatPhaseCondition.class, CombatPhaseCondition.CODEC);
            Condition.CODEC.register("AbilityCheck", AbilityCheckCondition.class, AbilityCheckCondition.CODEC);
        }
        catch (Throwable t)
        {
            LOGGER.atWarning().withCause(t).log("ability: CombatActionEvaluator unavailable — CAE"
                + " actions and conditions were not registered");
        }
    }

    // ======================== BUILDING A PRESS ========================
    /**
     * The request an AI press makes. Both the cast and the readiness probe are built here so they
     * cannot disagree.
     *
     * @param abilityId the ability, or null to resolve one from {@code slot} off the loadout
     * @param slot      a real loadout slot, or {@link NpcCastIntent#AI_SLOT}
     * @param input     interned through {@link Inputs}
     * @param move      a move by name, bypassing the bind table, or null
     * @param forced    skip the loadout and the learned gate
     */
    public static CastRequest request(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> caster, CastRequest.Purpose purpose,
                                      @Nullable String abilityId, @Nullable String bar, int slot, int input, @Nullable String move, boolean held, boolean forced)
    {
        CastRequest request = new CastRequest(store, access, caster, SOURCE, purpose);
        request.setSlot(slot)
            .setInput(input)
            .setInputHeld(held)
            // No client input for an NPC: derive the direction from actual motion against facing.
            .setDirection(MoveStates.derive(store, caster));

        if (abilityId != null && !abilityId.isEmpty())
        {
            request.setAbilityId(abilityId);
            // Opt-in, not implied by naming an ability: fixed also skips the learned gate.
            if (forced) request.setFixed(true);

            if (move != null && !move.isEmpty())
            {
                // The NPC's own (modded) copy: a granted mod may add moves the file does not have.
                ProgramRegistry.Compiled compiled = AbilityPrograms.of(access, store, caster, request.ability());
                int index = compiled != null ? compiled.indexOf(move) : -1;
                if (index >= 0) request.setMoveIndex(index);
            }
        }
        else
        {
            request.setBar(bar);
        }
        return request;
    }

    // ======================== READINESS ========================
    /** Dispatches the press as a probe and returns it (read {@code castable}, {@code blocked}, {@code remaining}). */
    public static CastRequest readiness(Store<EntityStore> store, ComponentAccessor<EntityStore> access,
                                        Ref<EntityStore> caster, @Nullable String abilityId,
                                        @Nullable String bar, int slot, int input,
                                        @Nullable String move, boolean forced)
    {
        CastRequest probe = request(store, access, caster, CastRequest.Purpose.PROBE,
            abilityId, bar, slot, input, move, false, forced);
        if (caster.isValid()) access.invoke(caster, probe);
        return probe;
    }

    public static boolean isReady(Store<EntityStore> store, ComponentAccessor<EntityStore> access,
                                  Ref<EntityStore> caster, @Nullable String abilityId,
                                  @Nullable String bar, int slot, int input,
                                  @Nullable String move, boolean forced)
    {
        // An Ability7 id answers with its own probe; Input/Bar/Slot/Forced are gen-4 press shapes.
        if (NpcAbility7.owns(abilityId)) return NpcAbility7.isReady(store, access, caster, abilityId, move);
        return readiness(store, access, caster, abilityId, bar, slot, input, move, forced).castable();
    }

    /** The store behind an accessor (a command buffer's, or the store itself). */
    @Nullable
    static Store<EntityStore> storeOf(ComponentAccessor<EntityStore> access)
    {
        if (access instanceof Store<EntityStore> store) return store;
        if (access instanceof com.hypixel.hytale.component.CommandBuffer<EntityStore> buffer) return buffer.getStore();
        return null;
    }

    // ======================== WHAT IS RUNNING ========================
    /**
     * Whether a cast is parked on this entity. The framework allows casting over yourself, but
     * {@code AbilityReady} treats busy as not ready by default so an NPC does not stomp its own windup.
     */
    public static boolean isBusy(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref)
    {
        if (ref == null || !ref.isValid()) return false;
        if (NpcAbility7.isBusy(access, ref)) return true;

        AbilityCast cast = access.getComponent(ref, AbilityCast.getComponentType());
        // A cast interrupted this tick (removal queued, id broken) is not busy.
        return cast != null && cast.castId == cast.duration.castId;
    }

    /** The live cast a press slot started, or null (the cast resolved inline). */
    @Nullable
    public static AbilityCast heldCast(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> caster, int slot)
    {
        if (caster == null || !caster.isValid()) return null;

        AbilityCast cast = access.getComponent(caster, AbilityCast.getComponentType());
        return cast != null && cast.slot >= 0 && cast.slot == slot ? cast : null;
    }

    /** What an unauthored {@code Phase} means. */
    public static final int ANY_PHASE = AbilityCast.Duration.NO_TAG;

    /**
     * Whether a matching cast is running on this entity (players and NPCs alike). Backs the
     * {@code AbilityActivity} sensor and condition; phases are matched by authored name.
     *
     * @param abilityId   or null for any
     * @param tagIndex    program tag, or negative for any
     * @param phaseTag    or {@link #ANY_PHASE}
     * @param minProgress bounds on the parked phase's 0..1 progress
     */
    public static boolean activityMatches(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                          @Nullable String abilityId, int tagIndex, int phaseTag,
                                          float minProgress, float maxProgress)
    {
        // Ability7 has no program tags or authored phases: only an unconstrained read can match it.
        boolean plain = tagIndex < 0 && phaseTag == ANY_PHASE && minProgress <= 0.0f && maxProgress >= 1.0f;
        if (abilityId == null || abilityId.isEmpty())
        {
            if (activityMatches(access, ref, (AbilityKey) null, tagIndex, phaseTag, minProgress, maxProgress)) return true;
            Store<EntityStore> store = storeOf(access);
            return plain && store != null && NpcAbility7.isRunning(store, access, ref, null);
        }
        if (NpcAbility7.owns(abilityId))
        {
            Store<EntityStore> store = storeOf(access);
            return plain && store != null && NpcAbility7.isRunning(store, access, ref, abilityId);
        }

        // A name no key was ever made for cannot be running.
        AbilityKey ability = AbilityKey.find(abilityId);
        return ability != null && activityMatches(access, ref, ability, tagIndex, phaseTag, minProgress, maxProgress);
    }

    /** @param ability or null for any */
    public static boolean activityMatches(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                          @Nullable AbilityKey ability, int tagIndex, int phaseTag,
                                          float minProgress, float maxProgress)
    {
        if (ref == null || !ref.isValid()) return false;

        AbilityCast cast = access.getComponent(ref, AbilityCast.getComponentType());
        if (cast == null) return false;

        Program program = cast.program;
        if (program == null) return false;

        if (ability != null && program.key() != ability) return false;
        if (tagIndex >= 0 && !program.tags().contains(tagIndex)) return false;

        AbilityCast.Duration schedule = cast.duration;
        // Already ended: no phase or progress to test, so it matches only an unconstrained query.
        if (schedule.castId != cast.castId)
            return phaseTag == ANY_PHASE && minProgress <= 0.0f && maxProgress >= 1.0f;

        if (phaseTag != ANY_PHASE && schedule.tag != phaseTag) return false;
        return schedule.fraction >= minProgress && schedule.fraction <= maxProgress;
    }

    /** The stance armed on an ability, or {@code ""}. */
    public static String stateOf(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                 @Nullable String abilityId)
    {
        if (ref == null || !ref.isValid() || abilityId == null || abilityId.isEmpty()) return "";

        // Through the entity: a mod may declare a state the file does not.
        ProgramRegistry.Compiled compiled = AbilityPrograms.of(access, ref, abilityId);
        if (compiled == null || !compiled.states().isDeclared()) return "";

        int index = AbilityStates.of(access, ref, abilityId, compiled.states());
        return index >= 0 ? compiled.states().name(index) : "";
    }

    /** 0 when unknown. */
    public static int levelOf(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                              @Nullable String abilityId)
    {
        if (ref == null || !ref.isValid() || abilityId == null || abilityId.isEmpty()) return 0;
        if (NpcAbility7.owns(abilityId))
        {
            Store<EntityStore> store = storeOf(access);
            return store != null ? NpcAbility7.levelOf(store, access, ref, abilityId) : 0;
        }

        AbilityStorageComponent storage = access.getComponent(ref, AbilityStorageComponent.getComponentType());
        LearnedAbility row = storage != null ? storage.getRow(abilityId) : null;
        return row != null ? row.level() : 0;
    }

    // ======================== ENDING THINGS ========================
    /**
     * Holds an NPC's plain melee (which the framework never sees) for {@code seconds}, the AI half of a
     * stun; blocking casts is separate. Uses the engine's {@code CombatSupport.attackPause}; the null
     * chain also drops the swing in flight.
     *
     * @param seconds 0 releases the hold now
     */
    public static void pauseAttacks(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> npc, float seconds)
    {
        if (npc == null || !npc.isValid()) return;

        try
        {
            CombatSupport support = access.getComponent(npc, CombatSupport.getComponentType());
            if (support != null) support.setExecutingAttack(null, false, Math.max(0.0f, seconds));
        }
        catch (Throwable ignored)
        {
            // NPC plugin absent, or the entity is a player: there are no attacks to pause.
        }
    }

    // ======================== THE CAE WATCHDOG ========================
    /** Completes the evaluator's pending action when a {@code Target: Self} session finishes. */
    public static void completeCaePending(ComponentAccessor<EntityStore> access, Ref<EntityStore> entity)
    {
        try
        {
            CombatActionEvaluator evaluator = access.getComponent(entity, CombatActionEvaluator.getComponentType());
            if (evaluator != null && evaluator.getCurrentAction() != null)
            {
                evaluator.completeCurrentAction(access, true, true);
                evaluator.clearTimeout();
            }
        }
        catch (Throwable ignored)
        {
            // CAE plugin absent: there is nothing to complete.
        }
    }

    /** Slack added to a {@code Target: Self} hold's length to get its watchdog deadline (no upper cap). */
    public static final float CAE_DEADLINE_GRACE_SECONDS = 1.5f;

    /**
     * Force-completes a stalled {@code Target: Self} current action.
     *
     * <p>Engine quirk: {@code EvaluatorTick} returns on a Self-target current action before it calls
     * {@code hasTimedOut}, so the evaluator's own timeout never runs for it. If the session is lost
     * before {@link #completeCaePending}, the NPC would stand in combat forever.
     * {@link NpcCastIntentSystem} calls this on {@link NpcCastIntent#caeOrphaned} or when
     * {@link NpcCastIntent#caeDeadlineSeconds} runs out. Other targets are left to the engine.
     *
     * @return true when a stalled action was force-completed
     */
    public static boolean breakStalledSelfAction(ComponentAccessor<EntityStore> access, Ref<EntityStore> entity)
    {
        try
        {
            CombatActionEvaluator evaluator = access.getComponent(entity, CombatActionEvaluator.getComponentType());
            if (evaluator == null) return false;

            CombatActionEvaluator.CombatOptionHolder holder = evaluator.getCurrentAction();
            if (holder == null) return false;

            CombatActionOption option = holder.getOption();
            if (option == null || option.getActionTarget() != CombatActionOption.Target.Self) return false;

            evaluator.completeCurrentAction(access, true, true);
            evaluator.clearTimeout();
            return true;
        }
        catch (Throwable ignored)
        {
            // CAE plugin absent: there is nothing to break.
            return false;
        }
    }
}
