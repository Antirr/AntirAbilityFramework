package me.antir.abilityframework.builtin.ability3.core.registry;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.lookup.BuilderCodecMapCodec;
import com.hypixel.hytale.codec.lookup.CodecMapCodec;
import com.hypixel.hytale.codec.lookup.Priority;

import java.util.Map;

import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.*;
import me.antir.abilityframework.builtin.ability3.combat.block.GuardAction;
import me.antir.abilityframework.builtin.ability3.api.cast.CastHandler;
import me.antir.abilityframework.builtin.ability3.api.cast.CastHandlers;
import me.antir.abilityframework.builtin.ability3.core.action.*;
import me.antir.abilityframework.builtin.ability3.core.action.combat.*;
import me.antir.abilityframework.builtin.ability3.core.action.control.*;
import me.antir.abilityframework.builtin.ability3.core.action.fx.*;
import me.antir.abilityframework.builtin.ability3.core.action.motion.*;
import me.antir.abilityframework.builtin.ability3.core.action.spawn.*;
import me.antir.abilityframework.builtin.ability3.core.action.state.*;
import me.antir.abilityframework.builtin.ability3.core.action.ui.*;
import me.antir.abilityframework.builtin.ability3.core.action.world.*;
import me.antir.abilityframework.builtin.ability3.core.action.guard.*;
import me.antir.abilityframework.builtin.ability3.core.dispatch.ChannelVariantProvider;
import me.antir.abilityframework.builtin.ability3.core.dispatch.FlagVariantProvider;
import me.antir.abilityframework.builtin.ability3.core.dispatch.MarkerVariantProvider;
import me.antir.abilityframework.builtin.ability3.core.dispatch.Variants;
import me.antir.abilityframework.builtin.ability3.core.query.*;
import me.antir.abilityframework.builtin.ability3.core.shape.*;
import me.antir.abilityframework.builtin.ability3.core.triggers.*;
import me.antir.abilityframework.builtin.ability3.core.unlock.requirement.*;
import me.antir.abilityframework.builtin.ability3.data.calc.*;
import me.antir.abilityframework.builtin.ability3.data.cost.*;
import me.antir.abilityframework.builtin.ability3.npc.NpcIntentVariantProvider;
import me.antir.abilityframework.builtin.ability3.debug.bench.BenchCountAction;
import me.antir.abilityframework.builtin.ability3.component.construct.AbilitiesInit;
import me.antir.abilityframework.builtin.ability3.component.construct.SummonInit;
import me.antir.abilityframework.builtin.ability3.component.construct.TamingInit;
import me.antir.abilityframework.builtin.ability3.core.spawn.SpawnStrategies;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockRequirement;
import me.antir.abilityframework.builtin.ability3.data.asset.AbilityAsset;
import me.antir.abilityframework.data.combat.DamageMetadataRegistry;
import me.antir.abilityframework.data.combat.IDamageMetadata;

/**
 * The framework's extension points (design doc 4.6). Every behavior type is a
 * "Type"-dispatched codec registry; plugins extend by registering, never by
 * touching framework code.
 *
 * <p>Third-party plugins should register through the engine's plugin-scoped registry
 * so their entries are removed when they unload:
 * {@code getCodecRegistry(AbilityRegistries.ACTIONS).register("MyAction", MyAction.class, MyAction.CODEC)}.
 * The static helpers below are for the framework's own bootstrap (same lifetime as
 * the maps themselves).
 */
public final class AbilityRegistries
{
    // The engine's no-arg map codecs dispatch on "Id"; our JSON vocabulary uses "Type".
    public static final BuilderCodecMapCodec<Action> ACTIONS = new BuilderCodecMapCodec<>("Type");
    public static final BuilderCodecMapCodec<IAbilityCost> COSTS = new BuilderCodecMapCodec<>("Type");
    public static final BuilderCodecMapCodec<Trigger> TRIGGERS = new BuilderCodecMapCodec<>("Type");
    public static final BuilderCodecMapCodec<Shape> SHAPES = new BuilderCodecMapCodec<>("Type");
    public static final BuilderCodecMapCodec<ConstructBehavior> BEHAVIORS = new BuilderCodecMapCodec<>("Type");
    /** Codec-valued (not builder-valued) so bridge codecs like the selector shorthand can register. */
    public static final CodecMapCodec<TargetQuery> QUERIES = new CodecMapCodec<>("Type");
    public static final BuilderCodecMapCodec<Calculator> CALCULATORS = new BuilderCodecMapCodec<>("Type");
    /**
     * Polymorphic damage descriptors, keyed by registered id — an ALIAS of the framework-wide
     * {@link DamageMetadataRegistry#TYPES}, not a registry of its own.
     *
     * <p>A descriptor is a claim about the game rather than about an ability generation, so one
     * registration has to serve gen-3's {@code Metadata} key, gen-4's, an item default and plain
     * Java. Register through {@link DamageMetadataRegistry} directly in new code; this and
     * {@link #registerDamageMetadata} remain because content already names them.
     */
    public static final Map<String, BuilderCodec<? extends IDamageMetadata>> DAMAGE_METADATA = DamageMetadataRegistry.TYPES;
    /** Field codec for the id-keyed {@code "Metadata"} object on DealDamage; preserves id as the map key. */
    public static final Codec<Map<String, IDamageMetadata>> DAMAGE_METADATA_CODEC = DamageMetadataRegistry.CODEC;
    /** Per-summon setup applied at spawn (taming mode, future component attachers). */
    public static final BuilderCodecMapCodec<SummonInit> SUMMON_INITS = new BuilderCodecMapCodec<>("Type");
    /** Ability UNLOCK gates (slottable/usable state), distinct from the cast-time guard {@link #ACTIONS}. */
    public static final BuilderCodecMapCodec<UnlockRequirement> UNLOCK_REQUIREMENTS = new BuilderCodecMapCodec<>("Type");

    private static boolean bootstrapped;

    private AbilityRegistries() {}

    public static void registerAction(String id, Class<? extends Action> type, BuilderCodec<? extends Action> codec)
    {
        ACTIONS.register(Priority.NORMAL, id, type, codec);
    }

    /**
     * Registers a {@link CastHandler} — host-mod work on the cast path itself (a vow that seals an
     * ability, a domain policy, a sentence), as opposed to a "Type"-dispatched authored behaviour.
     * Not a codec registry, but the same idea and the same front door: plugins extend by
     * registering here, never by touching framework code.
     *
     * <p>WHEN it runs is declared on the handler ({@code getPhase}), not chosen by which method
     * you called — so there is one registration point no matter how many phases exist.
     */
    public static void registerCastHandler(CastHandler handler)
    {
        CastHandlers.register(handler);
    }

    public static void unregisterCastHandler(CastHandler handler)
    {
        CastHandlers.unregister(handler);
    }

    public static void registerCost(String id, Class<? extends IAbilityCost> type, BuilderCodec<? extends IAbilityCost> codec)
    {
        COSTS.register(Priority.NORMAL, id, type, codec);
    }

    public static void registerQuery(String id, Class<? extends TargetQuery> type, Codec<? extends TargetQuery> codec)
    {
        QUERIES.register(Priority.NORMAL, id, type, codec);
    }

    public static void registerTrigger(String id, Class<? extends Trigger> type, BuilderCodec<? extends Trigger> codec)
    {
        TRIGGERS.register(Priority.NORMAL, id, type, codec);
    }

    public static void registerShape(String id, Class<? extends Shape> type, BuilderCodec<? extends Shape> codec)
    {
        SHAPES.register(Priority.NORMAL, id, type, codec);
    }

    public static void registerBehavior(String id, Class<? extends ConstructBehavior> type, BuilderCodec<? extends ConstructBehavior> codec)
    {
        BEHAVIORS.register(Priority.NORMAL, id, type, codec);
    }

    public static void registerCalculator(String id, Class<? extends Calculator> type, BuilderCodec<? extends Calculator> codec)
    {
        CALCULATORS.register(Priority.NORMAL, id, type, codec);
    }

    /** Registers framework-wide, through {@link DamageMetadataRegistry} — gen-4 and item defaults see it too. */
    public static void registerDamageMetadata(String id, BuilderCodec<? extends IDamageMetadata> codec)
    {
        DamageMetadataRegistry.register(id, codec);
    }

    public static void registerSummonInit(String id, Class<? extends SummonInit> type, BuilderCodec<? extends SummonInit> codec)
    {
        SUMMON_INITS.register(Priority.NORMAL, id, type, codec);
    }

    public static void registerUnlockRequirement(String id, Class<? extends UnlockRequirement> type, BuilderCodec<? extends UnlockRequirement> codec)
    {
        UNLOCK_REQUIREMENTS.register(Priority.NORMAL, id, type, codec);
    }

    /**
     * Registers a new ability "Type" — an {@link AbilityAsset} subclass with its own
     * codec — into the SAME shared ability map (the way base Hytale Interactions extend:
     * one Type-dispatched registry, many subtypes). The subclass flows through the same
     * asset store, {@code AbilityDefinitions} table, and compile path; no new asset map is
     * created. Build the codec off the base so it inherits the Parent/MaxLevel machinery:
     * {@code BuilderCodec.builder(MyAsset.class, MyAsset::new, AbilityAsset.CODEC).append(...)},
     * and override {@code selfCodec()}/{@code inheritFrom()} on the subclass. Call from a
     * plugin's setup, before assets load.
     */
    public static void registerAbilityType(String type, Class<? extends AbilityAsset> cls, BuilderCodec<? extends AbilityAsset> codec)
    {
        AbilityAsset.MAP_CODEC.register(type, cls, codec);
    }

    /** Registers the built-in vocabulary. Idempotent. */
    public static synchronized void bootstrap()
    {
        if (bootstrapped) return;
        bootstrapped = true;

        SpawnStrategies.bootstrap();

        registerAction("If", IfAction.class, IfAction.CODEC);
        registerAction("Random", RandomAction.class, RandomAction.CODEC);
        registerAction("Roll", RollAction.class, RollAction.CODEC);
        registerAction("Fail", FailAction.class, FailAction.CODEC);
        registerAction("Optional", OptionalAction.class, OptionalAction.CODEC);
        registerAction("And", AndAction.class, AndAction.CODEC);
        registerAction("Or", OrAction.class, OrAction.CODEC);
        registerAction("ForEachTarget", ForEachTargetAction.class, ForEachTargetAction.CODEC);
        registerAction("AtRandomPoint", AtRandomPointAction.class, AtRandomPointAction.CODEC);
        registerAction("DealDamage", DealDamageAction.class, DealDamageAction.CODEC);
        registerAction("ApplyEffect", ApplyEffectAction.class, ApplyEffectAction.CODEC);
        registerAction("AddEffectStacks", AddEffectStacksAction.class, AddEffectStacksAction.CODEC);
        registerAction("ModifyStat", ModifyStatAction.class, ModifyStatAction.CODEC);
        registerAction("ModifyAttribute", ModifyAttributeAction.class, ModifyAttributeAction.CODEC);
        // Standing keyed modifier on a stat BOUND — the lasting counterpart to ModifyStat's value write.
        registerAction("AddStatModifier", AddStatModifierAction.class, AddStatModifierAction.CODEC);
        registerAction("Knockback", KnockbackAction.class, KnockbackAction.CODEC);
        registerAction("WaterWalk", WaterWalkAction.class, WaterWalkAction.CODEC);
        registerAction("Blink", BlinkAction.class, BlinkAction.CODEC);
        registerAction("DebugLog", DebugLogAction.class, DebugLogAction.CODEC);
        registerAction("DebugShape", DebugShapeAction.class, DebugShapeAction.CODEC);
        registerAction("Notify", NotifyAction.class, NotifyAction.CODEC);
        registerAction("AttachToTarget", AttachToTargetAction.class, AttachToTargetAction.CODEC);
        registerAction("ApplyProjectileReaction", ApplyProjectileReactionAction.class, ApplyProjectileReactionAction.CODEC);
        registerAction("RemoveProjectileReaction", RemoveProjectileReactionAction.class, RemoveProjectileReactionAction.CODEC);
        registerAction("SpawnConstruct", SpawnConstructAction.class, SpawnConstructAction.CODEC);
        registerAction("SummonNpc", SummonNpcAction.class, SummonNpcAction.CODEC);
        registerAction("UnsummonNpc", UnsummonNpcAction.class, UnsummonNpcAction.CODEC);
        registerAction("CaptureSummon", CaptureSummonAction.class, CaptureSummonAction.CODEC);
        registerAction("CommandSummon", CommandSummonAction.class, CommandSummonAction.CODEC);
        registerAction("StealOwnership", StealOwnershipAction.class, StealOwnershipAction.CODEC);
        registerAction("ExpandSummonCapacity", ExpandSummonCapacityAction.class, ExpandSummonCapacityAction.CODEC);
        registerAction("SetFaction", SetFactionAction.class, SetFactionAction.CODEC);
        registerAction("DesummonGroup", DesummonGroupAction.class, DesummonGroupAction.CODEC);

        registerSummonInit("Taming", TamingInit.class, TamingInit.CODEC);
        registerSummonInit("Abilities", AbilitiesInit.class, AbilitiesInit.CODEC);
        registerAction("ModifyReservoir", ModifyReservoirAction.class, ModifyReservoirAction.CODEC);
        // The cost vocabulary: "Cost" = self-guarding check (+ optional spend via Consume);
        // "ApplyCost" = the unconditional clamped drain that never gates.
        registerAction("Cost", CostAction.class, CostAction.CODEC);
        registerAction("ApplyCost", ApplyCostAction.class, ApplyCostAction.CODEC);
        registerAction("RemoveEffect", RemoveEffectAction.class, RemoveEffectAction.CODEC);
        registerAction("ChangeState", ChangeStateAction.class, ChangeStateAction.CODEC);
        registerAction("FireSignal", FireSignalAction.class, FireSignalAction.CODEC);
        registerAction("EndCast", EndCastAction.class, EndCastAction.CODEC);
        registerAction("Delay", DelayAction.class, DelayAction.CODEC);
        registerAction("MovementSwitch", MovementSwitchAction.class, MovementSwitchAction.CODEC);
        registerAction("Invulnerable", InvulnerableAction.class, InvulnerableAction.CODEC);
        // Guard/parry: raise in a hold channel's OnStart, drop in its OnEnd (OnEnd runs on release,
        // completion AND interrupt — the post-channel payload would strand the guard).
        registerAction("Guard", GuardAction.class, GuardAction.CODEC);
        registerAction("EndGuard", GuardAction.class, GuardAction.END_CODEC);
        registerAction("Repeat", RepeatAction.class, RepeatAction.CODEC);
        // Suspension vocabulary (moves-runners-dispatch design 4.2).
        registerAction("Channel", ChannelAction.class, ChannelAction.CODEC);
        registerAction("Channeled", ChanneledAction.class, ChanneledAction.CODEC);
        registerAction("Windup", WindupAction.class, WindupAction.CODEC);
        registerAction("StopRunners", StopRunnersAction.class, StopRunnersAction.CODEC);
        registerAction("Chargeable", ChargeableAction.class, ChargeableAction.CODEC);
        registerAction("Suspend", SuspendAction.class, SuspendAction.SUSPEND_CODEC);
        registerAction("Resume", SuspendAction.class, SuspendAction.RESUME_CODEC);
        registerAction("ToggleSuspend", SuspendAction.class, SuspendAction.TOGGLE_CODEC);
        registerAction("DestroyBlocks", DestroyBlocksAction.class, DestroyBlocksAction.CODEC);
        registerAction("PlaceBlocks", PlaceBlocksAction.class, PlaceBlocksAction.CODEC);
        registerAction("ApplyImpulse", ApplyImpulseAction.class, ApplyImpulseAction.CODEC);
        registerAction("Pull", PullAction.class, PullAction.CODEC);
        registerAction("Pin", PinEntitiesAction.class, PinEntitiesAction.CODEC);
        registerAction("Unpin", UnpinEntitiesAction.class, UnpinEntitiesAction.CODEC);
        registerAction("CaptureValue", CaptureValueAction.class, CaptureValueAction.CODEC);
        // Prioritised fallback list + sustained-work meter. Together they let an ability be pointed at
        // a SITUATION ("mend the worst thing wrong") rather than at one effect, without a branch chain.
        registerAction("Selector", SelectorAction.class, SelectorAction.CODEC);
        registerAction("Progress", ProgressAction.class, ProgressAction.CODEC);
        registerAction("SetFlag", FlagAction.class, FlagAction.CODEC);
        registerAction("SetMoveSlot", SetMoveSlotAction.class, SetMoveSlotAction.SET_CODEC);
        registerAction("ResetMoveSlot", SetMoveSlotAction.class, SetMoveSlotAction.RESET_CODEC);
        registerAction("ResetMoveBar", SetMoveSlotAction.class, SetMoveSlotAction.RESET_ALL_CODEC);
        registerAction("SelectAbility", SelectAbilityAction.class, SelectAbilityAction.CODEC);
        registerAction("SetBarSlot", SetBarSlotAction.class, SetBarSlotAction.CODEC);
        registerAction("CastBarSlot", CastBarSlotAction.class, CastBarSlotAction.CODEC);
        registerAction("PlayAnimation", PlayAnimationAction.class, PlayAnimationAction.CODEC);
        registerAction("StopAnimation", StopAnimationAction.class, StopAnimationAction.CODEC);
        registerAction("SpawnParticle", SpawnParticleAction.class, SpawnParticleAction.CODEC);
        registerAction("SpawnModelParticle", SpawnModelParticleAction.class, SpawnModelParticleAction.CODEC);
        registerAction("SpawnBlockParticle", SpawnBlockParticleAction.class, SpawnBlockParticleAction.CODEC);
        registerAction("PlaySound", PlaySoundAction.class, PlaySoundAction.CODEC);
        registerAction("CameraShake", CameraShakeAction.class, CameraShakeAction.CODEC);
        registerAction("RunInteraction", RunInteractionAction.class, RunInteractionAction.CODEC);
        registerAction("BenchCount", BenchCountAction.class, BenchCountAction.CODEC);
        registerAction("GrantExperience", GrantExperienceAction.class, GrantExperienceAction.CODEC);
        registerAction("FilterTargets", FilterTargetsAction.class, FilterTargetsAction.CODEC);
        registerAction("ThrottleTargets", ThrottleTargetsAction.class, ThrottleTargetsAction.CODEC);
        registerAction("SuppressAbilities", SuppressAbilitiesAction.class, SuppressAbilitiesAction.CODEC);
        registerAction("MarkSureHit", MarkSureHitAction.class, MarkSureHitAction.CODEC);
        registerAction("MarkTarget", MarkTargetAction.class, MarkTargetAction.CODEC);
        registerAction("CaptureRef", CaptureRefAction.class, CaptureRefAction.CODEC);
        registerAction("ConsumeRef", ConsumeRefAction.class, ConsumeRefAction.CODEC);
        registerAction("ActivateAbility", ActivateAbilityAction.class, ActivateAbilityAction.SET_CODEC);
        registerAction("DeactivateAbility", ActivateAbilityAction.class, ActivateAbilityAction.CLEAR_CODEC);
        registerAction("SetCooldownByTag", SetCooldownByTagAction.class, SetCooldownByTagAction.CODEC);
        registerAction("ModifyCooldown", ModifyCooldownAction.class, ModifyCooldownAction.CODEC);
        registerAction("TriggerCooldown", TriggerCooldownAction.class, TriggerCooldownAction.CODEC);
        registerAction("LaunchConstruct", LaunchConstructAction.class, LaunchConstructAction.CODEC);
        registerAction("StopProjectile", StopProjectileAction.class, StopProjectileAction.CODEC);
        registerAction("MoveConstruct", MoveConstructAction.class, MoveConstructAction.CODEC);
        registerAction("Volley", VolleyAction.class, VolleyAction.CODEC);
        registerAction("WeightedVolley", WeightedVolleyAction.class, WeightedVolleyAction.CODEC);
        registerAction("RunBundle", RunBundleAction.class, RunBundleAction.CODEC);
        registerAction("WeaponTrail", WeaponTrailAction.class, WeaponTrailAction.CODEC);
        registerAction("ApplyVelocity", ApplyVelocityAction.class, ApplyVelocityAction.CODEC);
        registerAction("HoldInFront", HoldInFrontAction.class, HoldInFrontAction.CODEC);
        registerAction("Freeze", FreezeAction.class, FreezeAction.CODEC);
        registerAction("AddComponent", AddComponentAction.class, AddComponentAction.CODEC);
        registerAction("RemoveComponent", RemoveComponentAction.class, RemoveComponentAction.CODEC);
        registerAction("ThrowEntity", ThrowEntityAction.class, ThrowEntityAction.CODEC);
        registerAction("PlaceRelative", PlaceRelativeAction.class, PlaceRelativeAction.CODEC);
        registerAction("Grip", GripAction.class, GripAction.CODEC);
        registerAction("ReleaseGrip", ReleaseGripAction.class, ReleaseGripAction.CODEC);
        registerAction("Cling", ClingToTargetAction.class, ClingToTargetAction.CODEC);
        registerAction("Face", FaceEntityAction.class, FaceEntityAction.CODEC);
        registerAction("CancelThrow", CancelThrowAction.class, CancelThrowAction.CODEC);
        registerAction("Turn", TurnAction.class, TurnAction.CODEC);

        registerTrigger("OnDamageTaken", OnDamageTakenTrigger.class, OnDamageTakenTrigger.CODEC);
        registerTrigger("OnDealtDamage", OnDealtDamageTrigger.class, OnDealtDamageTrigger.CODEC);
        registerTrigger("OnKill", OnKillTrigger.class, OnKillTrigger.CODEC);
        registerTrigger("OnDeath", OnDeathTrigger.class, OnDeathTrigger.CODEC);
        registerTrigger("OnTickInterval", OnTickIntervalTrigger.class, OnTickIntervalTrigger.CODEC);
        registerTrigger("OnLevelUp", OnLevelUpTrigger.class, OnLevelUpTrigger.CODEC);
        registerTrigger("OnSelect", OnSelectTrigger.class, OnSelectTrigger.CODEC);
        registerTrigger("OnDeselect", OnDeselectTrigger.class, OnDeselectTrigger.CODEC);
        registerTrigger("OnUnslotted", OnUnslottedTrigger.class, OnUnslottedTrigger.CODEC);
        registerTrigger("OnSlotTap", OnSlotTapTrigger.class, OnSlotTapTrigger.CODEC);
        registerTrigger("OnMovementState", OnMovementStateTrigger.class, OnMovementStateTrigger.CODEC);
        registerTrigger("OnAttributeChanged", OnAttributeChangedTrigger.class, OnAttributeChangedTrigger.CODEC);
        registerTrigger("OnSignal", OnSignalTrigger.class, OnSignalTrigger.CODEC);
        registerTrigger("OnStatThreshold", OnStatThresholdTrigger.class, OnStatThresholdTrigger.CODEC);
        registerTrigger("OnAttributeThreshold", OnAttributeThresholdTrigger.class, OnAttributeThresholdTrigger.CODEC);
        registerTrigger("OnCastOther", OnCastOtherTrigger.class, OnCastOtherTrigger.CODEC);
        registerTrigger("OnVolume", OnVolumeTrigger.class, OnVolumeTrigger.CODEC);
        registerTrigger("Interaction", InteractionTrigger.class, InteractionTrigger.CODEC);

        // Non-movement variant sources (Interaction trigger "Variants"): channel/marker/flag,
        // each plain or parameterized ("Channeling:Cast", "Marked:SureHit", "Flag:BlueFist").
        Variants.registerProvider(new ChannelVariantProvider());
        Variants.registerProvider(new MarkerVariantProvider());
        Variants.registerProvider(new FlagVariantProvider());
        // The AI's stand-in for held inputs: bits the NPC's current press asked for, so an
        // evaluator can reach a crouch-variant move it has no crouch key to select.
        Variants.registerProvider(new NpcIntentVariantProvider());

        // GUARD actions (the old condition vocabulary, ids preserved): self-guarding pure
        // checks that abort the cast via ctx.result — legal in the gate prefix, probeable
        // by If/Not/the AI. Composites are the And/Or actions above; Charges/OncePerCast
        // are self-guarding EFFECT actions (they mutate) and live after the commit marker.
        registerAction("Always", AlwaysGuard.class, AlwaysGuard.CODEC);
        registerAction("Chance", ChanceGuard.class, ChanceGuard.CODEC);
        registerAction("Value", ValueGuard.class, ValueGuard.CODEC);
        registerAction("Charge", ChargeGuard.class, ChargeGuard.CODEC);
        registerAction("ChargeLevel", ChargeLevelGuard.class, ChargeLevelGuard.CODEC);
        registerAction("Charges", ChargesAction.class, ChargesAction.CODEC);
        registerAction("Level", LevelGuard.class, LevelGuard.CODEC);
        registerAction("FetchValue", FetchValueAction.class, FetchValueAction.CODEC);
        registerAction("HasFlag", HasFlagAction.class, HasFlagAction.CODEC);
        registerAction("HasEffect", HasEffectGuard.class, HasEffectGuard.CODEC);
        registerAction("OncePerCast", OncePerCastAction.class, OncePerCastAction.CODEC);
        registerAction("Stat", StatGuard.class, StatGuard.CODEC);
        registerAction("StatFraction", StatFractionGuard.class, StatFractionGuard.CODEC);
        registerAction("OnCooldown", OnCooldownGuard.class, OnCooldownGuard.CODEC);
        registerAction("Not", NotGuard.class, NotGuard.CODEC);
        registerAction("Restored", RestoredGuard.class, RestoredGuard.CODEC);
        registerAction("Query", QueryGuard.class, QueryGuard.CODEC);
        registerAction("Sneaking", SneakingGuard.class, SneakingGuard.CODEC);
        registerAction("Airborne", AirborneGuard.class, AirborneGuard.CODEC);
        registerAction("Wall", WallGuard.class, WallGuard.CODEC);

        // Unlock requirements (slottable/usable gating) — a distinct vocabulary from cast guards.
        registerUnlockRequirement("AbilityLevel", AbilityLevelRequirement.class, AbilityLevelRequirement.CODEC);
        registerUnlockRequirement("AbilityUnlocked", AbilityUnlockedRequirement.class, AbilityUnlockedRequirement.CODEC);
        registerUnlockRequirement("Stat", StatRequirement.class, StatRequirement.CODEC);
        registerUnlockRequirement("Attribute", AttributeRequirement.class, AttributeRequirement.CODEC);
        registerUnlockRequirement("Data", DataRequirement.class, DataRequirement.CODEC);
        registerUnlockRequirement("All", AllRequirement.class, AllRequirement.CODEC);
        registerUnlockRequirement("Any", AnyRequirement.class, AnyRequirement.CODEC);
        registerUnlockRequirement("Not", NotRequirement.class, NotRequirement.CODEC);

        registerCost("Stat", StatCost.class, StatCost.CODEC);
        registerCost("Data", DataCost.class, DataCost.CODEC);
        registerCost("Attribute", AttributeCost.class, AttributeCost.CODEC);
        registerCost("Flag", FlagCost.class, FlagCost.CODEC);
        registerCost("Ref", RefCost.class, RefCost.CODEC);
        registerCost("Charge", ChargeCost.class, ChargeCost.CODEC);

        registerShape("Sphere", SphereShape.class, SphereShape.CODEC);
        registerShape("SphereShell", SphereShellShape.class, SphereShellShape.CODEC);
        registerShape("DomeShell", DomeShellShape.class, DomeShellShape.CODEC);
        registerShape("Box", BoxShape.class, BoxShape.CODEC);
        registerShape("Disc", DiscShape.class, DiscShape.CODEC);

        registerBehavior("Homing", HomingBehavior.class, HomingBehavior.CODEC);
        registerBehavior("Controlled", ControlledBehavior.class, ControlledBehavior.CODEC);
        registerBehavior("Orbit", OrbitBehavior.class, OrbitBehavior.CODEC);
        registerBehavior("FollowOwner", FollowOwnerBehavior.class, FollowOwnerBehavior.CODEC);
        registerBehavior("FreezeWhenSeen", FreezeWhenSeenBehavior.class, FreezeWhenSeenBehavior.CODEC);
        registerBehavior("FollowLook", FollowLookBehavior.class, FollowLookBehavior.CODEC);
        registerBehavior("SignalListener", SignalListenerBehavior.class, SignalListenerBehavior.CODEC);
        registerBehavior("Projectile", ProjectileBehavior.class, ProjectileBehavior.CODEC);
        registerBehavior("Clash", ClashBehavior.class, ClashBehavior.CODEC);
        registerBehavior("Tether", TetherBehavior.class, TetherBehavior.CODEC);

        registerCalculator("Stat", StatCalculator.class, StatCalculator.CODEC);
        registerCalculator("Attribute", AttributeCalculator.class, AttributeCalculator.CODEC);
        registerCalculator("Expression", ExpressionCalculator.class, ExpressionCalculator.CODEC);
        registerCalculator("MissingStat", MissingStatCalculator.class, MissingStatCalculator.CODEC);
        registerCalculator("Charge", ChargeCalculator.class, ChargeCalculator.CODEC);
        registerCalculator("Constant", ConstantCalculator.class, ConstantCalculator.CODEC);
        registerCalculator("Sum", CompositeCalculator.class, CompositeCalculator.SUM_CODEC);
        registerCalculator("Product", CompositeCalculator.class, CompositeCalculator.PRODUCT_CODEC);
        registerCalculator("Clamp", ClampCalculator.class, ClampCalculator.CODEC);

        registerQuery("Self", SelfQuery.class, SelfQuery.CODEC);
        registerQuery("Gripped", GrippedQuery.class, GrippedQuery.CODEC);
        registerQuery("Marked", MarkedQuery.class, MarkedQuery.CODEC);
        registerQuery("Sphere", SphereQuery.class, SphereQuery.CODEC);
        // Eye-origin crosshair ray with a working Filter — the engine "Raycast"
        // selector raycasts from the FEET and ignores its entity filter.
        registerQuery("Ray", RayQuery.class, RayQuery.CODEC);
        // Engine selector shorthand: the query "Type" doubles as the engine selector
        // "Type" and the same object decodes straight through SelectorType.CODEC.
        registerQuery("Horizontal", SelectorQuery.class, SelectorQuery.SHORTHAND_CODEC);
        registerQuery("Stab", SelectorQuery.class, SelectorQuery.SHORTHAND_CODEC);
        registerQuery("Raycast", SelectorQuery.class, SelectorQuery.SHORTHAND_CODEC);
        registerQuery("AOECircle", SelectorQuery.class, SelectorQuery.SHORTHAND_CODEC);
        registerQuery("AOECylinder", SelectorQuery.class, SelectorQuery.SHORTHAND_CODEC);
        // Longhand registers last so SelectorQuery encodes/maps back to "Selector".
        registerQuery("Selector", SelectorQuery.class, SelectorQuery.CODEC);
    }
}
