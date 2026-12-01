package me.antir.abilityframework.builtin.ability3;

import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.combat.block.AbilityDataFlagBlockingProvider;
import me.antir.abilityframework.builtin.ability3.combat.block.BlockingProviders;
import me.antir.abilityframework.builtin.ability3.combat.block.GuardState;
import me.antir.abilityframework.builtin.ability3.combat.block.GuardStateBlockingProvider;
import me.antir.abilityframework.builtin.ability3.combat.block.GuardSystem;
import me.antir.abilityframework.builtin.ability3.combat.clash.MeleeClashSystem;
import me.antir.abilityframework.builtin.ability3.combat.clash.StrikeWindow;
import me.antir.abilityframework.builtin.ability3.component.*;
import me.antir.abilityframework.builtin.ability3.component.Marker.*;
import me.antir.abilityframework.builtin.ability3.component.book.*;
import me.antir.abilityframework.builtin.ability3.component.construct.*;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.*;
import me.antir.abilityframework.builtin.ability3.component.runtime.CastState;
import me.antir.abilityframework.builtin.ability3.component.runtime.PendingChannelRestore;
import me.antir.abilityframework.builtin.ability3.component.runtime.Runners;
import me.antir.abilityframework.builtin.ability3.component.runtime.Suspension;
import me.antir.abilityframework.builtin.ability3.core.action.ComponentTypes;
import me.antir.abilityframework.builtin.ability3.core.dispatch.InputArm;
import me.antir.abilityframework.builtin.ability3.core.dispatch.MovementStateWatch;
import me.antir.abilityframework.builtin.ability3.core.slots.SlotTapTracker;
import me.antir.abilityframework.builtin.ability3.data.data.DataExtensions;
import me.antir.abilityframework.builtin.ability3.npc.CombatClock;
import me.antir.abilityframework.builtin.ability3.npc.NpcAbilityIntent;
import me.antir.abilityframework.builtin.ability3.world.cluster.BlockCluster;

/**
 * Every component type the module owns, grouped by domain. Registration order inside a group is
 * free, but the groups themselves run in the order {@link #register} calls them — and a few
 * neighbours here are genuinely order-bound (the combat seams' {@code init()} must precede any
 * {@code Damage} being built, and the JSON aliases need their types registered first), so keep
 * each block intact rather than resorting it.
 *
 * <p>Package-private plumbing for {@link AbilitiesModule}, which stays the one public front door:
 * the {@code AbilitiesModule.xxxType()} accessors read these fields directly.
 */
final class ComponentRegistrar
{
    // ======================== THE ABILITY BOOK, SPLIT ========================
    // Each stands alone, may be absent, and reads back its resting value through AbilityBooks.
    // Nothing keys off slot index.
    static ComponentType<EntityStore, AbilitySlots> abilitySlots;
    static ComponentType<EntityStore, AbilityExperience> abilityExperience;
    static ComponentType<EntityStore, AbilityStates> abilityStates;
    static ComponentType<EntityStore, AbilityToggles> abilityToggles;
    static ComponentType<EntityStore, AbilityModifiers> abilityModifiers;
    static ComponentType<EntityStore, AbilityLocks> abilityLocks;
    static ComponentType<EntityStore, AbilityCooldowns> abilityCooldowns;

    // ======================== LOADOUT / CAST RUNTIME ========================
    static ComponentType<EntityStore, AbilityLoadout> abilityLoadout;
    static ComponentType<EntityStore, AbilityUnlocks> abilityUnlocks;
    static ComponentType<EntityStore, AbilityData> abilityData;
    static ComponentType<EntityStore, Runners> runners;
    static ComponentType<EntityStore, CastState> castState;
    static ComponentType<EntityStore, PendingChannelRestore> pendingChannelRestore;
    static ComponentType<EntityStore, ResolvedSlots> resolvedSlots;
    static ComponentType<EntityStore, SlotTapTracker> slotTapTracker;
    static ComponentType<EntityStore, AbilityHolderState> abilityHolderState;
    static ComponentType<EntityStore, MovementStateWatch> movementStateWatch;
    static ComponentType<EntityStore, InputArm> inputArm;

    // ======================== NPC ========================
    static ComponentType<EntityStore, NpcCaster> npcCaster;
    static ComponentType<EntityStore, NpcAbilityIntent> npcAbilityIntent;
    static ComponentType<EntityStore, CombatClock> combatClock;

    // ======================== CONSTRUCTS ========================
    static ComponentType<EntityStore, Construct> construct;
    static ComponentType<EntityStore, Reservoir> reservoir;
    static ComponentType<EntityStore, Suspension> suspension;
    static ComponentType<EntityStore, Sequencer> sequencer;
    static ComponentType<EntityStore, Area> area;
    static ComponentType<EntityStore, BlockStructure> blockStructure;
    static ComponentType<EntityStore, ConstructInteractions> constructInteractions;
    static ComponentType<EntityStore, ProjectileAttachment> projectileAttachment;
    static ComponentType<EntityStore, ProjectileReaction> projectileReaction;
    static ComponentType<EntityStore, LaunchIntent> launchIntent;

    // ======================== SUMMONS ========================
    static ComponentType<EntityStore, SummonTracker> summonTracker;
    static ComponentType<EntityStore, SummonTaming> summonTaming;
    static ComponentType<EntityStore, SummonCapacity> summonCapacity;
    static ComponentType<EntityStore, FactionMembership> factionMembership;

    // ======================== MARKERS / COMBAT / WORLD ========================
    static ComponentType<EntityStore, BasicMarker> marker;
    static ComponentType<EntityStore, CombatXpEligible> combatXpEligible;
    static ComponentType<EntityStore, GuardState> guardState;
    static ComponentType<EntityStore, StrikeWindow> strikeWindow;
    static ComponentType<EntityStore, ThrownMotion> thrownMotion;
    static ComponentType<EntityStore, PullHold> pullHold;
    static ComponentType<EntityStore, GrippedEntity> grippedEntity;
    static ComponentType<EntityStore, WaterWalk> waterWalk;
    static ComponentType<EntityStore, BlockCluster> blockCluster;

    private ComponentRegistrar() {}

    static void register(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        registerBook(entityRegistry);
        registerCastRuntime(entityRegistry);
        registerConstructs(entityRegistry);
        registerSummons(entityRegistry);
        registerNpc(entityRegistry);
        registerMarkersAndCombat(entityRegistry);
        registerAliases();
        registerDispatch(entityRegistry);
    }

    // ======================== THE ABILITY BOOK, SPLIT ========================
    private static void registerBook(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        abilitySlots = entityRegistry.registerComponent(AbilitySlots.class, "AntirAbilitySlots", AbilitySlots.CODEC);
        abilityExperience = entityRegistry.registerComponent(AbilityExperience.class, "AntirAbilityExperience", AbilityExperience.CODEC);
        abilityStates = entityRegistry.registerComponent(AbilityStates.class, "AntirAbilityStates", AbilityStates.CODEC);
        abilityToggles = entityRegistry.registerComponent(AbilityToggles.class, "AntirAbilityToggles", AbilityToggles.CODEC);
        abilityCooldowns = entityRegistry.registerComponent(AbilityCooldowns.class, "AntirAbilityCooldowns", AbilityCooldowns.CODEC);
        abilityModifiers = entityRegistry.registerComponent(AbilityModifiers.class, "AntirAbilityModifiers", AbilityModifiers.CODEC);
        // Session-local by design: the granting constructs are session-scoped, so a lock must not
        // survive a restart (see AbilityLocks).
        abilityLocks = entityRegistry.registerComponent(AbilityLocks.class, AbilityLocks::new);
    }

    // ======================== LOADOUT / CAST RUNTIME ========================
    private static void registerCastRuntime(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        abilityLoadout = entityRegistry.registerComponent(AbilityLoadout.class, "AntirAbilityLoadout", AbilityLoadout.CODEC);
        abilityUnlocks = entityRegistry.registerComponent(AbilityUnlocks.class, AbilityUnlocks::new);
        abilityData = entityRegistry.registerComponent(AbilityData.class, "AntirAbilityData", AbilityData.CODEC);
        // Non-persistent by design: runners are combat-scoped, relog clears them
        // (moves-runners-dispatch design 13.5); slot state (combo hints/overrides) likewise.
        runners = entityRegistry.registerComponent(Runners.class, Runners::new);
        // Given a codec, unlike Runners, for ONE reason: a stance flagged Persistent has to come
        // back. The codec writes only those entries — every move timeline, wind-up and grip is
        // still session-local (design 13.5) — and decodes them into a restore list the tick
        // systems never see, so a half-formed entry can never be woken.
        castState = entityRegistry.registerComponent(CastState.class, "AntirCastState", CastState.CODEC);
        pendingChannelRestore = entityRegistry.registerComponent(PendingChannelRestore.class, PendingChannelRestore::new);
        resolvedSlots = entityRegistry.registerComponent(ResolvedSlots.class, ResolvedSlots::new);
        slotTapTracker = entityRegistry.registerComponent(SlotTapTracker.class, SlotTapTracker::new);
        // Session-only scratch for AbilityHolderSystem — never persisted, re-derived from the held item.
        abilityHolderState = entityRegistry.registerComponent(AbilityHolderState.class, AbilityHolderState::new);
    }

    // ======================== CONSTRUCTS ========================
    private static void registerConstructs(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        construct = entityRegistry.registerComponent(Construct.class, "AntirConstruct", Construct.CODEC);
        reservoir = entityRegistry.registerComponent(Reservoir.class, "AntirReservoir", Reservoir.CODEC);
        suspension = entityRegistry.registerComponent(Suspension.class, "AntirSuspension", Suspension.CODEC);
        sequencer = entityRegistry.registerComponent(Sequencer.class, Sequencer::new);
        area = entityRegistry.registerComponent(Area.class, Area::new);
        constructInteractions = entityRegistry.registerComponent(ConstructInteractions.class, ConstructInteractions::new);
        blockStructure = entityRegistry.registerComponent(BlockStructure.class, BlockStructure::new);
        projectileAttachment = entityRegistry.registerComponent(ProjectileAttachment.class, ProjectileAttachment::new);
        projectileReaction = entityRegistry.registerComponent(ProjectileReaction.class, ProjectileReaction::new);
        launchIntent = entityRegistry.registerComponent(LaunchIntent.class, LaunchIntent::new);
        // Each construct behavior is its own queryable component (design doc 8.8), registered through
        // BehaviorRegistry so its type resolves by class and BuilderSystem can fan attach/detach over it.
        // System-backed prototypes (Barrier, SureHit) are NOT here — they work through bake, not attach.
        BehaviorRegistry.register(entityRegistry, HomingBehavior.class, HomingBehavior::new);
        BehaviorRegistry.register(entityRegistry, ControlledBehavior.class, ControlledBehavior::new);
        BehaviorRegistry.register(entityRegistry, OrbitBehavior.class, OrbitBehavior::new);
        BehaviorRegistry.register(entityRegistry, FollowOwnerBehavior.class, FollowOwnerBehavior::new);
        BehaviorRegistry.register(entityRegistry, FollowLookBehavior.class, FollowLookBehavior::new);
        BehaviorRegistry.register(entityRegistry, FreezeWhenSeenBehavior.class, FreezeWhenSeenBehavior::new);
        BehaviorRegistry.register(entityRegistry, SignalListenerBehavior.class, SignalListenerBehavior::new);
        BehaviorRegistry.register(entityRegistry, ProjectileBehavior.class, ProjectileBehavior::new);
        BehaviorRegistry.register(entityRegistry, ClashBehavior.class, ClashBehavior::new);
        BehaviorRegistry.register(entityRegistry, TetherBehavior.class, TetherBehavior::new);
    }

    // ======================== SUMMONS ========================
    private static void registerSummons(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        // Owner-side taming memory = per-summonable TameData extension instances on AbilityData,
        // keyed "<abilityId>=Taming" — the type registers here, instances attach dynamically when
        // taming first touches a summonable.
        DataExtensions.register(TameData.class, TameData.TYPE_KEY, TameData.CODEC, TameData::new);
        BehaviorRegistry.register(entityRegistry, TamedSummonBehavior.class, TamedSummonBehavior::new);
        summonTracker = entityRegistry.registerComponent(SummonTracker.class, "AntirSummonTracker", SummonTracker.CODEC);
        summonTaming = entityRegistry.registerComponent(SummonTaming.class, "AntirSummonTaming", SummonTaming.CODEC);
        summonCapacity = entityRegistry.registerComponent(SummonCapacity.class, "AntirSummonCapacity", SummonCapacity.CODEC);
        factionMembership = entityRegistry.registerComponent(FactionMembership.class, "AntirFactionMembership", FactionMembership.CODEC);
    }

    // ======================== NPC ========================
    private static void registerNpc(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        npcCaster = entityRegistry.registerComponent(NpcCaster.class, NpcCaster::new);
        npcAbilityIntent = entityRegistry.registerComponent(NpcAbilityIntent.class, NpcAbilityIntent::new);
        combatClock = entityRegistry.registerComponent(CombatClock.class, CombatClock::new);
    }

    // ======================== MARKERS / COMBAT / WORLD ========================
    private static void registerMarkersAndCombat(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        marker = MarkerRegistry.register(entityRegistry, BasicMarker.class, BasicMarker::new);
        combatXpEligible = entityRegistry.registerComponent(CombatXpEligible.class, CombatXpEligible::new);
        // A raised guard. Transient on purpose: a persisted one would restore a defender
        // permanently blocking with no channel left to drop it.
        guardState = entityRegistry.registerComponent(GuardState.class, GuardState::new);
        // Registers the GuardSystem.REFLECTED meta key (marks unguardable parry retaliation) before
        // any Damage can be built, and wires the blocking seam. The GuardState provider goes FIRST
        // because it reports the guard's REAL cone, so geometry consumers (the ARCANE hit-zone
        // resolver) agree with what GuardSystem actually mitigated; the flag provider stays behind
        // it for guards that only SetFlag "Blocking". Content plugins register further providers.
        GuardSystem.init();
        BlockingProviders.register(new GuardStateBlockingProvider());
        BlockingProviders.register(new AbilityDataFlagBlockingProvider());
        // A live melee strike's clash window — transient for the same reason as the guard.
        // init() registers the MeleeClashSystem.RESOLVED meta key (marks clash-adjudicated hits)
        // before any Damage can be built, the GuardSystem.init() idiom.
        strikeWindow = entityRegistry.registerComponent(StrikeWindow.class, StrikeWindow::new);
        MeleeClashSystem.init();
        thrownMotion = entityRegistry.registerComponent(ThrownMotion.class, ThrownMotion::new);
        pullHold = entityRegistry.registerComponent(PullHold.class, PullHold::new);
        grippedEntity = entityRegistry.registerComponent(GrippedEntity.class, GrippedEntity::new);
        waterWalk = entityRegistry.registerComponent(WaterWalk.class, WaterWalk::new);
        blockCluster = entityRegistry.registerComponent(BlockCluster.class, BlockCluster::new);
    }

    // ======================== JSON COMPONENT ALIASES ========================
    private static void registerAliases()
    {
        // JSON names for AddComponent/RemoveComponent. These components stay factory-only on
        // purpose — naming them in the engine registry would also persist them, and a saved
        // PullHold/GrippedEntity would restore a dangling Ref. The alias buys addressability
        // without persistence: attach and strip work, authoring field data does not.
        ComponentTypes.alias("ThrownMotion", thrownMotion);
        ComponentTypes.alias("PullHold", pullHold);
        ComponentTypes.alias("GrippedEntity", grippedEntity);
        ComponentTypes.alias("WaterWalk", waterWalk);
        ComponentTypes.alias("ProjectileReaction", projectileReaction);
        ComponentTypes.alias("ProjectileAttachment", projectileAttachment);
        ComponentTypes.alias("CombatXpEligible", combatXpEligible);
    }

    // ======================== INPUT / MOVEMENT DISPATCH ========================
    private static void registerDispatch(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        movementStateWatch = entityRegistry.registerComponent(MovementStateWatch.class, MovementStateWatch::new);
        inputArm = entityRegistry.registerComponent(InputArm.class, InputArm::new);
    }
}
