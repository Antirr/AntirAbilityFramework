package me.antir.abilityframework.builtin.ability3;

import com.hypixel.hytale.assetstore.event.LoadedAssetsEvent;
import com.hypixel.hytale.assetstore.map.DefaultAssetMap;
import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.event.EventRegistry;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import com.hypixel.hytale.server.core.asset.type.itemanimation.config.ItemPlayerAnimations;
import com.hypixel.hytale.server.core.command.system.CommandRegistry;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageCause;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.Interaction;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import com.hypixel.hytale.server.core.plugin.PluginBase;
import com.hypixel.hytale.server.core.plugin.registry.CodecMapRegistry;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.AbilityFrameworkPlugin;
import me.antir.abilityframework.builtin.ability3.component.*;
import me.antir.abilityframework.builtin.ability3.component.Marker.*;
import me.antir.abilityframework.builtin.ability3.component.book.*;
import me.antir.abilityframework.builtin.ability3.component.construct.*;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.*;
import me.antir.abilityframework.builtin.ability3.component.resource.*;
import me.antir.abilityframework.builtin.ability3.data.asset.*;
import me.antir.abilityframework.builtin.ability3.interaction.*;
import me.antir.abilityframework.builtin.ability3.world.cluster.BlockCluster;
import me.antir.abilityframework.builtin.ability3.command.AbilityCommand;
import me.antir.abilityframework.builtin.ability3.component.runtime.PendingChannelRestore;
import me.antir.abilityframework.builtin.ability3.api.cast.CastDispatch;
import me.antir.abilityframework.builtin.ability3.component.runtime.CastState;
import me.antir.abilityframework.builtin.ability3.component.runtime.Runners;
import me.antir.abilityframework.builtin.ability3.component.runtime.Suspension;
import me.antir.abilityframework.builtin.ability3.core.action.fx.PlayAnimationAction;
import me.antir.abilityframework.builtin.ability3.core.dispatch.MovementStateWatch;
import me.antir.abilityframework.builtin.ability3.core.dispatch.InputArm;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.program.ModifierVariantHandler;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistry;
import me.antir.abilityframework.builtin.ability3.core.runner.RunnerService;
import me.antir.abilityframework.builtin.ability3.core.shape.ShapeAsset;
import me.antir.abilityframework.builtin.ability3.core.slots.SlotActivateInteraction;
import me.antir.abilityframework.builtin.ability3.core.slots.SlotCycleInteraction;
import me.antir.abilityframework.builtin.ability3.core.slots.SlotTapTracker;
import me.antir.abilityframework.builtin.ability3.core.unlock.AbilityUnlockService;
import me.antir.abilityframework.builtin.ability3.data.AbilityContextPool;
import me.antir.abilityframework.builtin.ability3.debug.bench.BenchState;
import me.antir.abilityframework.builtin.ability3.data.bundle.Bundle;
import me.antir.abilityframework.builtin.ability3.data.bundle.BundleAsset;
import me.antir.abilityframework.builtin.ability3.data.bundle.BundleRegistry;
import me.antir.abilityframework.builtin.ability3.integration.TitleAbilityModifierEffect;
import me.antir.abilityframework.builtin.ability3.integration.TitleRequirement;
import me.antir.abilityframework.builtin.ability3.integration.triggervolumes.VolumeEffects;
import me.antir.abilityframework.builtin.ability3.integration.triggervolumes.VolumeRunEvent;
import me.antir.abilityframework.builtin.ability3.integration.triggervolumes.VolumeTriggerBridge;
import me.antir.abilityframework.builtin.ability3.integration.triggervolumes.VolumeZoneEvent;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityCastRequestEvent;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityExperienceEvent;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityHoldEvent;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityLevelUpEvent;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityUnlockEvent;
import me.antir.abilityframework.builtin.ability3.api.events.runner.QueuedPressEvent;
import me.antir.abilityframework.builtin.ability3.api.events.runner.RunnerStopEvent;
import me.antir.abilityframework.builtin.ability3.data.Factions;
import me.antir.abilityframework.builtin.ability3.authoring.CodeDemoAbility;
import me.antir.abilityframework.builtin.ability3.socket.AbilitySockets;
import me.antir.abilityframework.builtin.ability3.systems.*;
import me.antir.abilityframework.builtin.ability3.vfx.VfxContent;
import me.antir.abilityframework.builtin.ability3.npc.CombatClock;
import me.antir.abilityframework.builtin.ability3.npc.NpcAbilities;
import me.antir.abilityframework.builtin.ability3.npc.NpcAbilityIntent;
import me.antir.abilityframework.builtin.ability3.data.item.AbilityHolderExtension;
import me.antir.abilityframework.builtin.itemExtension.data.ItemExtensions;
import me.antir.abilityframework.builtin.ability3.combat.block.GuardState;
import me.antir.abilityframework.builtin.ability3.combat.clash.StrikeWindow;
import me.antir.abilityframework.builtin.ability3.systems.construct.projectile.ProjectileActionDrainSystem;
import me.antir.abilityframework.builtin.titles.data.effect.ITitleEffect;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

public final class AbilitiesModule extends JavaPlugin
{
    private static final Map<PluginBase, AbilityRegistry> pluginRegistries = new WeakHashMap<>();
    private static AbilitiesModule instance;

    public AbilitiesModule(JavaPluginInit init)
    {
        super(init);
        instance = this;
    }

    public static AbilitiesModule get() {
        return instance;
    }

    @Override
    protected void setup()
    {
        AbilityRegistries.bootstrap();
        // Optional specializations layered on the generic seams (asset subtype registry).
        AbilitySockets.bootstrap();

        // Restraint used to live here, as two LaneMatrix cells (Cast x Held, Cast x Thrown). It is
        // AUTHORED now: the restraining ability locks its victim's book from the Held channel's
        // OnStart (SuppressAbilities, Unless: ["Escape"]) and lifts it in OnEnd. A sourced lock is
        // tag-selective and resolves into isCastable, so the wheel and the AI SEE what is locked
        // instead of pressing into a silent rejection.

        // Example faction relations (demo content alongside the summon/ abilities): two opposing
        // player teams. Real deployments declare their own relations here or from a content plugin.
        Factions.setHostile("red", "blue");

        ComponentRegistryProxy<EntityStore> entityStore = getEntityStoreRegistry();
        entityStore.registerEntityEventType(AbilityCastRequestEvent.class);
        entityStore.registerEntityEventType(AbilityHoldEvent.class);
        entityStore.registerEntityEventType(VolumeRunEvent.class);
        entityStore.registerEntityEventType(VolumeZoneEvent.class);
        entityStore.registerEntityEventType(RunnerStopEvent.class);
        entityStore.registerEntityEventType(QueuedPressEvent.class);
        entityStore.registerEntityEventType(AbilityExperienceEvent.class);
        entityStore.registerEntityEventType(AbilityLevelUpEvent.class);
        entityStore.registerEntityEventType(AbilityUnlockEvent.class);
        entityStore.registerWorldEventType(AbilitySystems.SchedulerSystem.PollEvent.class);
        entityStore.registerWorldEventType(ProjectileActionDrainSystem.DrainEvent.class);
        entityStore.registerWorldEventType(ConstructSystems.ActionDrainSystem.DrainEvent.class);

        registerAssets();
        registerCommands(getCommandRegistry());
        registerEntityRegistry(entityStore);
        registerEvents(getEventRegistry());
        registerCodecs();
        registerInteractions(getCodecRegistry(Interaction.CODEC));
        AbilityFrameworkPlugin.registerJoinHook(AbilityFrameworkPlugin.JOIN_ABILITY3, this::onPlayerJoin);

        // Prototyping kit particle tints (named colours the core registry resolves).
        VfxContent.bootstrap();
        // Proof: an ability authored fully in code (pre-defined action + a custom code-only action).
        CodeDemoAbility.bootstrap();
    }

    // Store paths are relative to the pack's Server/ root; files live in
    // resources/Server/curves and resources/Server/abilities.
    public void registerAssets()
    {
        AssetRegistrar.register();
    }

    public void registerCommands(CommandRegistry commandRegistry)
    {
        commandRegistry.registerCommand(new AbilityCommand());
    }

    public void registerEntityRegistry(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        ComponentRegistrar.register(entityRegistry);
        ResourceRegistrar.register(entityRegistry);
        SystemRegistrar.register(entityRegistry);
    }

    public void registerEvents(EventRegistry eventRegistry)
    {
        // Engine TriggerVolumes seam: the generic AAF effect verbs (AafCastAbility/AafRunActions) and
        // the OnVolume trigger bridge. Content-specific volume effects (e.g. ARCANE barrier capture) and
        // their orphan sweeps are registered by the owning content plugin.
        VolumeEffects.bootstrap();
        VolumeTriggerBridge.install(eventRegistry);

        eventRegistry.register(LoadedAssetsEvent.class, CurveAsset.class, this::onCurvesLoaded);
        eventRegistry.register(LoadedAssetsEvent.class, AbilityAsset.class, this::onAbilitiesLoaded);
        eventRegistry.register(LoadedAssetsEvent.class, ShapeAsset.class, this::onShapesLoaded);
        eventRegistry.register(LoadedAssetsEvent.class, ConstructAsset.class, this::onConstructsLoaded);
        eventRegistry.register(LoadedAssetsEvent.class, ModifierAsset.class, this::onModifiersLoaded);
        eventRegistry.register(LoadedAssetsEvent.class, BundleAsset.class, this::onBundlesLoaded);
        // Animation clip durations are cached for PlayAnimation auto-clear; drop them on reload.
        eventRegistry.register(LoadedAssetsEvent.class, ItemPlayerAnimations.class, this::onItemAnimationsLoaded);
        // Stat/cause refs bake to indices at link; relink when those stores (re)load so
        // custom stats (e.g. the ARCANE pack's) resolve regardless of pack/store order.
        eventRegistry.register(LoadedAssetsEvent.class, EntityStatType.class, this::onStatsLoaded);
        eventRegistry.register(LoadedAssetsEvent.class, DamageCause.class, this::onCausesLoaded);
        // Effect refs (ApplyEffect, barrier sure-hit/collapse hooks) resolve at link —
        // pack-supplied effects (Arcane_Domain_Burnout...) may load after our stores.
        eventRegistry.register(LoadedAssetsEvent.class, EntityEffect.class, this::onEffectsLoaded);

    }

    public void onPlayerJoin(Ref<EntityStore> ref, Store<EntityStore> store)
    {
        // AbilitySlots is THE always-present ability component (design doc 5.1): ensure every
        // player carries one even before they learn anything, so the slot-table-gated cast
        // systems (AbilityRequestSystem/AbilityHoldSystem) process their input. A FORCED
        // item-bound cast (a weapon's Primary) must fire for a brand-new player who has never
        // learned an ability — without this the request event lands on no matching entity.
        //
        // It is the ONE exception to the absent-by-default rule the other six components follow:
        // the archetype gate is what those systems query on, so it has to exist to be matched.
        store.ensureAndGetComponent(ref, abilitySlotsType());
        // The loadout rides alongside the book so held-item slot bars (SlotLayoutRegistry) and the
        // /aaf slot commands have a component to install onto from the very first tick.
        store.ensureAndGetComponent(ref, abilityLoadoutType());
        // New client session = cold first-person Action slot; clear the prime mark so the next
        // Action-slot animation re-warms it (see PlayAnimationAction).
        var uuidComp = store.getComponent(ref, UUIDComponent.getComponentType());
        if (uuidComp != null) PlayAnimationAction.resetFpPrime(uuidComp.getUuid());
        // Rebuild the transient unlock-requirements component from the persisted flags.
        AbilityUnlockService.reseed(store, ref);
        // Persistent channels: a stance that was up at logout is put back. The decision is made
        // HERE, where rejoining is the actual event; the install itself needs a CommandBuffer,
        // which only a system tick provides, so the tag hands the work one tick forward. Nothing
        // is tagged for a player who was holding nothing, so the restore query stays empty.
        CastState casts = store.getComponent(ref, castStateType());
        if (casts != null && casts.restoreCount() > 0)
            store.ensureAndGetComponent(ref, pendingChannelRestoreType());
    }

    public void registerCodecs()
    {
        // Items that grant their abilities while held (AbilityHolderSystem honours it).
        ItemExtensions.register(AbilityHolderExtension.class, AbilityHolderExtension.KEYED_CODEC);

        ITitleEffect.CODEC.register("AbilityModifier", TitleAbilityModifierEffect.class, TitleAbilityModifierEffect.CODEC);

        AbilityRegistries.registerUnlockRequirement("Title", TitleRequirement.class, TitleRequirement.CODEC);
        // WHICH program a cast runs is decided on the cast seam, first in every PRECHECK walk — so
        // the handlers after it read the caster's modifier variant, and a host mod can substitute
        // again on top of it. The framework registers through the same front door host mods use.
        AbilityRegistries.registerCastHandler(new ModifierVariantHandler());
        // NPC/AI door: role sensors+actions and CAE combat actions/conditions (best-effort).
        NpcAbilities.bootstrap();
    }

    public void registerInteractions(CodecMapRegistry.Assets<Interaction,?> interactionRegistry)
    {
        interactionRegistry
                .register("CastAbility", CastAbilityInteraction.class, CastAbilityInteraction.CODEC)
                .register("CastAbilityAtSlot", CastAbilityAtSlotInteraction.class, CastAbilityAtSlotInteraction.CODEC)
                .register("CastMove", CastMoveInteraction.class, CastMoveInteraction.CODEC)
                .register("CastInput", CastInputInteraction.class, CastInputInteraction.CODEC)
                .register("LearnAbility", LearnAbilityInteraction.class, LearnAbilityInteraction.CODEC)
                .register("UnlearnAbility", UnlearnAbilityInteraction.class, UnlearnAbilityInteraction.CODEC)
                .register("LearnTalent", LearnTalentInteraction.class, LearnTalentInteraction.CODEC)
                .register("RemoveTalent", RemoveTalentInteraction.class, RemoveTalentInteraction.CODEC)
                .register("GrantAbilityExperience", GrantAbilityExperienceInteraction.class, GrantAbilityExperienceInteraction.CODEC)
                .register("CycleAbilitySlot", CycleAbilitySlotInteraction.class, CycleAbilitySlotInteraction.CODEC)
                .register("CycleLoadout", CycleLoadoutInteraction.class, CycleLoadoutInteraction.CODEC)
                .register("SlotActivate", SlotActivateInteraction.class, SlotActivateInteraction.CODEC)
                .register("SlotCycle", SlotCycleInteraction.class, SlotCycleInteraction.CODEC)
                .register("AAFNoop", NoopInteraction.class, NoopInteraction.CODEC);
    }

    /** Direct code-ability registration: {@code AbilityFrameworkPlugin.get().registerAbility(asset)}. */
    public static void registerAbility(AbilityAsset asset)
    {
        AbilityDefinitions.registerCodeAbility(asset);
    }

    /**
     * The framework-held registry for a depending plugin (PluginBase-getter style):
     * {@code AbilityFrameworkPlugin.get().getAbilityRegistry(this).registerAction(...)}.
     * One instance per plugin; codec registrations unwind when that plugin unloads.
     */
    public synchronized AbilityRegistry getAbilityRegistry(PluginBase plugin) {
        return pluginRegistries.computeIfAbsent(plugin, AbilityRegistry::of);
    }

    /**
     * AssetMap's
     */
    public static IndexedLookupTableAssetMap<String, AbilityAsset> getAbilityAssetMap() {
        return AssetRegistrar.abilityAssetMap();
    }

    public static IndexedLookupTableAssetMap<String, ConstructAsset> getConstructAssetMap() {
        return AssetRegistrar.constructAssetMap();
    }

    public static IndexedLookupTableAssetMap<String, ModifierAsset> getModifierAssetMap() {
        return AssetRegistrar.modifierAssetMap();
    }

    public static CurveAsset getCurveAssets(String id) {
        return AssetRegistrar.curveAsset(id);
    }

    public static IndexedLookupTableAssetMap<String, CurveAsset> getCurveAssetMap() {
        return AssetRegistrar.curveAssetMap();
    }

    public static IndexedLookupTableAssetMap<String, ShapeAsset> getShapeAssetMap() {
        return AssetRegistrar.shapeAssetMap();
    }

    /**
     * Component Types
     */

    // ---- the ability book, split into independent id-keyed components (reach these through AbilityBooks, which folds in absence-defaults) ----
    public static ComponentType<EntityStore, AbilitySlots> abilitySlotsType() {
        return ComponentRegistrar.abilitySlots;
    }

    public static ComponentType<EntityStore, AbilityExperience> abilityExperienceType() {
        return ComponentRegistrar.abilityExperience;
    }

    public static ComponentType<EntityStore, AbilityStates> abilityStatesType() {
        return ComponentRegistrar.abilityStates;
    }

    public static ComponentType<EntityStore, AbilityToggles> abilityTogglesType() {
        return ComponentRegistrar.abilityToggles;
    }

    public static ComponentType<EntityStore, AbilityCooldowns> abilityCooldownsType() {
        return ComponentRegistrar.abilityCooldowns;
    }

    public static ComponentType<EntityStore, AbilityModifiers> abilityModifiersType() {
        return ComponentRegistrar.abilityModifiers;
    }

    public static ComponentType<EntityStore, AbilityLocks> abilityLocksType() {
        return ComponentRegistrar.abilityLocks;
    }

    public static ComponentType<EntityStore, BlockCluster> getBlockClusterType() {
        return ComponentRegistrar.blockCluster;
    }

    public static ComponentType<EntityStore, AbilityLoadout> abilityLoadoutType() {
        return ComponentRegistrar.abilityLoadout;
    }

    public static ComponentType<EntityStore, AbilityUnlocks> abilityUnlocksType() {
        return ComponentRegistrar.abilityUnlocks;
    }

    public static ComponentType<EntityStore, AbilityData> abilityDataType() {
        return ComponentRegistrar.abilityData;
    }

    public static ComponentType<EntityStore, PendingChannelRestore> pendingChannelRestoreType() {
        return ComponentRegistrar.pendingChannelRestore;
    }

    public static ComponentType<EntityStore, Runners> runnersType() {
        return ComponentRegistrar.runners;
    }

    public static ComponentType<EntityStore, CastState> castStateType() {
        return ComponentRegistrar.castState;
    }

    public static ComponentType<EntityStore, ResolvedSlots> resolvedSlotsType() {
        return ComponentRegistrar.resolvedSlots;
    }

    public static ComponentType<EntityStore, SlotTapTracker> slotTapTrackerType() {
        return ComponentRegistrar.slotTapTracker;
    }

    public static ComponentType<EntityStore, AbilityHolderState> abilityHolderStateType() {
        return ComponentRegistrar.abilityHolderState;
    }

    /** Npc */
    public static ComponentType<EntityStore, NpcCaster> npcCasterType() {
        return ComponentRegistrar.npcCaster;
    }

    public static ComponentType<EntityStore, NpcAbilityIntent> npcAbilityIntentType() {
        return ComponentRegistrar.npcAbilityIntent;
    }

    public static ComponentType<EntityStore, CombatClock> combatClockType() {
        return ComponentRegistrar.combatClock;
    }

    /** Constructs */
    public static ComponentType<EntityStore, Construct> getConstructType() {
        return ComponentRegistrar.construct;
    }

    public static ComponentType<EntityStore, ConstructInteractions> constructInteractionsType() {
        return ComponentRegistrar.constructInteractions;
    }

    public static ComponentType<EntityStore, Reservoir> reservoirType() {
        return ComponentRegistrar.reservoir;
    }

    public static ComponentType<EntityStore, Suspension> suspensionType() {
        return ComponentRegistrar.suspension;
    }

    public static ComponentType<EntityStore, Sequencer> sequencerType() {
        return ComponentRegistrar.sequencer;
    }

    public static ComponentType<EntityStore, Area> areaType() {
        return ComponentRegistrar.area;
    }

    public static ComponentType<EntityStore, BlockStructure> blockStructureType() {
        return ComponentRegistrar.blockStructure;
    }

    public static ComponentType<EntityStore, ProjectileBehavior> abilityProjectileType() {
        return ProjectileBehavior.componentType();
    }

    public static ComponentType<EntityStore, ProjectileAttachment> projectileAttachmentType() {
        return ComponentRegistrar.projectileAttachment;
    }

    public static ComponentType<EntityStore, ProjectileReaction> projectileReactionType() {
        return ComponentRegistrar.projectileReaction;
    }

    /** Summons */
    public static ComponentType<EntityStore, SummonTracker> summonTrackerType() {
        return ComponentRegistrar.summonTracker;
    }

    public static ComponentType<EntityStore, SummonTaming> summonTamingType() {
        return ComponentRegistrar.summonTaming;
    }

    public static ComponentType<EntityStore, SummonCapacity> summonCapacityType() {
        return ComponentRegistrar.summonCapacity;
    }

    public static ComponentType<EntityStore, FactionMembership> factionMembershipType() {
        return ComponentRegistrar.factionMembership;
    }

    /** Markers */
    public static ComponentType<EntityStore, BasicMarker> markerType() {
        return ComponentRegistrar.marker;
    }

    public static ComponentType<EntityStore, PullHold> pullHoldType() {
        return ComponentRegistrar.pullHold;
    }

    public static ComponentType<EntityStore, ThrownMotion> thrownMotionType() {
        return ComponentRegistrar.thrownMotion;
    }

    public static ComponentType<EntityStore, WaterWalk> waterWalkType() {
        return ComponentRegistrar.waterWalk;
    }

    public static ComponentType<EntityStore, GrippedEntity> grippedEntityType() {
        return ComponentRegistrar.grippedEntity;
    }

    public static ComponentType<EntityStore, CombatXpEligible> combatXpEligibleType() {
        return ComponentRegistrar.combatXpEligible;
    }

    public static ComponentType<EntityStore, GuardState> guardStateType() {
        return ComponentRegistrar.guardState;
    }

    public static ComponentType<EntityStore, StrikeWindow> strikeWindowType() {
        return ComponentRegistrar.strikeWindow;
    }

    public ComponentType<EntityStore, MovementStateWatch> getMovementStateWatchComponentType() {
        return ComponentRegistrar.movementStateWatch;
    }

    public ComponentType<EntityStore, InputArm> getInputArmComponentType() {
        return ComponentRegistrar.inputArm;
    }

    /**
     * ResourceTypes
     * */
    public static ResourceType<EntityStore, AbilityScheduler> schedulerType() {
        return ResourceRegistrar.scheduler;
    }

    public static ResourceType<EntityStore, CastDispatch> castDispatchType() {
        return ResourceRegistrar.castDispatch;
    }

    public static ResourceType<EntityStore, RunnerService> runnerServiceType() {
        return ResourceRegistrar.runnerService;
    }

    public static ResourceType<EntityStore, ChunkCache> chunkCacheType() {
        return ResourceRegistrar.chunkCache;
    }

    public static ResourceType<EntityStore, AbilityContextPool> contextPoolType() {
        return ResourceRegistrar.contextPool;
    }

    /** Unsure */
    public static ResourceType<EntityStore, CastHitRegistry> castHitRegistryType() {
        return ResourceRegistrar.castHitRegistry;
    }

    public static ResourceType<EntityStore, CombatContributionRegistry> combatContributionRegistryType() {
        return ResourceRegistrar.combatContributionRegistry;
    }

    /** Constructs */
    public static ResourceType<EntityStore, ConstructActionStage> constructActionStageType() {
        return ResourceRegistrar.constructActionStage;
    }

    public static ComponentType<EntityStore, LaunchIntent> launchIntentType() {
        return ComponentRegistrar.launchIntent;
    }

    public static ResourceType<EntityStore, PendingComponents> pendingComponentsType() {
        return ResourceRegistrar.pendingComponents;
    }

    public static ResourceType<EntityStore, ClashLedger> clashLedgerType() {
        return ResourceRegistrar.clashLedger;
    }

    public static ResourceType<EntityStore, BenchState> benchStateType() {
        return ResourceRegistrar.benchState;
    }

    private void onItemAnimationsLoaded(LoadedAssetsEvent<String,
            ItemPlayerAnimations,
            DefaultAssetMap<String, ItemPlayerAnimations>> event)
    {
        PlayAnimationAction.clearDurationCache();
    }

    private void onStatsLoaded(LoadedAssetsEvent<String, EntityStatType, IndexedLookupTableAssetMap<String, EntityStatType>> event)
    {
        AbilityDefinitions.recompileAll();
        ConstructDefinitions.recompileAll();
    }

    private void onCausesLoaded(LoadedAssetsEvent<String, DamageCause, IndexedLookupTableAssetMap<String, DamageCause>> event)
    {
        AbilityDefinitions.recompileAll();
        ConstructDefinitions.recompileAll();
    }

    private void onEffectsLoaded(LoadedAssetsEvent<String, EntityEffect, IndexedLookupTableAssetMap<String, EntityEffect>> event)
    {
        AbilityDefinitions.recompileAll();
        ConstructDefinitions.recompileAll();
    }

    private void onCurvesLoaded(LoadedAssetsEvent<String, CurveAsset, IndexedLookupTableAssetMap<String, CurveAsset>> event)
    {
        AbilityDefinitions.recompileAll();
        ConstructDefinitions.recompileAll();
    }

    private void onAbilitiesLoaded(LoadedAssetsEvent<String, AbilityAsset, IndexedLookupTableAssetMap<String, AbilityAsset>> event)
    {
        AbilityDefinitions.onAssetsLoaded(event.getLoadedAssets());
        // A hot reload can add/remove Unlock gates on abilities players already hold; reseed
        // online players so the new gates apply (and removed ones clear) without a relog.
        reseedOnlinePlayers();
    }

    private void onShapesLoaded(LoadedAssetsEvent<String, ShapeAsset, IndexedLookupTableAssetMap<String, ShapeAsset>> event)
    {
        // Dependents re-resolve their ShapeValues during the recompile.
        AbilityDefinitions.recompileAll();        ConstructDefinitions.recompileAll();
    }

    private void onConstructsLoaded(LoadedAssetsEvent<String, ConstructAsset, IndexedLookupTableAssetMap<String, ConstructAsset>> event)
    {
        ConstructDefinitions.onAssetsLoaded(event.getLoadedAssets());
    }

    private void onModifiersLoaded(LoadedAssetsEvent<String, ModifierAsset, IndexedLookupTableAssetMap<String, ModifierAsset>> event)
    {
        // Variants recompile lazily against the new modifier definitions.
        AbilityDefinitions.recompileAll();
    }

    private void onBundlesLoaded(LoadedAssetsEvent<String, BundleAsset, DefaultAssetMap<String, BundleAsset>> event)
    {
        // Rebuild the bundle table, then recompile abilities so RunBundle references re-inline
        // against the (re)loaded bundles regardless of asset load order.
        List<Bundle> bundles = new ArrayList<>();
        for (BundleAsset asset : event.getLoadedAssets().values())
            if (asset != null && asset.getId() != null && !asset.getId().isEmpty()) bundles.add(asset.toBundle());

        BundleRegistry.registerAll(bundles);
        AbilityDefinitions.recompileAll();
    }

    private static void reseedOnlinePlayers()
    {
        for (PlayerRef player : Universe.get().getPlayers())
        {
            var ref = player.getReference();
            if (ref == null || !ref.isValid()) continue;
            var store = ref.getStore();

            // Component writes belong to the world thread, not the asset-load thread.
            store.getExternalData().getWorld().execute(() -> AbilityUnlockService.reseed(store, ref));
        }
    }
}
