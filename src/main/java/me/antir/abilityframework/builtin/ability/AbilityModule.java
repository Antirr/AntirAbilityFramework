package me.antir.abilityframework.builtin.ability;

import com.hypixel.hytale.assetstore.AssetMap;
import com.hypixel.hytale.assetstore.AssetRegistry;
import com.hypixel.hytale.assetstore.AssetStore;
import com.hypixel.hytale.assetstore.JsonAsset;
import com.hypixel.hytale.assetstore.event.LoadedAssetsEvent;
import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.util.Config;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.SystemGroup;
import com.hypixel.hytale.event.EventRegistry;
import com.hypixel.hytale.server.core.asset.HytaleAssetStore;
import com.hypixel.hytale.server.core.asset.type.camera.CameraEffect;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.asset.type.particle.config.ParticleSystem;
import com.hypixel.hytale.server.core.asset.type.soundevent.config.SoundEvent;
import com.hypixel.hytale.server.core.command.system.CommandRegistry;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageCause;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.Interaction;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.RootInteraction;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.server.OpenCustomUIInteraction;
import com.hypixel.hytale.server.core.plugin.PluginBase;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import com.hypixel.hytale.server.core.plugin.registry.CodecMapRegistry;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.AbilityFrameworkPlugin;
import me.antir.abilityframework.builtin.ability.commands.AbilityCommands;
import me.antir.abilityframework.builtin.ability.components.AbilityBlockingComponent;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.components.AbilityCooldownsComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityDataComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityRecordsComponent;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.CastableViewComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityUnlocksComponent;
import me.antir.abilityframework.builtin.ability.data.unlock.Unlocking;
import me.antir.abilityframework.builtin.ability.data.unlock.requirements.AbilityRequirement;
import me.antir.abilityframework.builtin.ability.data.unlock.requirements.AnyRequirement;
import me.antir.abilityframework.builtin.ability.data.unlock.requirements.DataRequirement;
import me.antir.abilityframework.builtin.ability.data.unlock.requirements.AllRequirement;
import me.antir.abilityframework.builtin.ability.data.unlock.requirements.AttributeRequirement;
import me.antir.abilityframework.builtin.ability.data.unlock.requirements.NotRequirement;
import me.antir.abilityframework.builtin.ability.data.unlock.requirements.StatRequirement;
import me.antir.abilityframework.builtin.ability.npc.CombatClock;
import me.antir.abilityframework.builtin.ability.npc.CombatPhase;
import me.antir.abilityframework.builtin.ability.npc.NpcAbilities;
import me.antir.abilityframework.builtin.ability.npc.NpcCastIntent;
import me.antir.abilityframework.builtin.ability.npc.NpcCastIntentSystem;
import me.antir.abilityframework.builtin.ability.systems.SummonSystems;
import me.antir.abilityframework.builtin.ability.systems.SummonTamingSystems;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Summoned;
import me.antir.abilityframework.builtin.ability.components.markers.Summoner;
import me.antir.abilityframework.builtin.ability.data.summon.SummonTames;
import me.antir.abilityframework.builtin.ability.systems.StateGuardSystems;
import me.antir.abilityframework.builtin.ability.systems.UnlockSystems;
import me.antir.abilityframework.builtin.ability.components.runtime.input.CastQueue;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.StandingWork;
import me.antir.abilityframework.builtin.ability.data.cast.CastLanes;
import me.antir.abilityframework.builtin.ability.data.cast.CastSources;
import me.antir.abilityframework.builtin.ability.data.cast.InputSource;
import me.antir.abilityframework.builtin.ability.components.AbilityLoadoutComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityStorageComponent;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityRefs;
import me.antir.abilityframework.builtin.ability.components.runtime.scratch.AnimationSlots;
import me.antir.abilityframework.builtin.ability.components.runtime.input.InputState;
import me.antir.abilityframework.builtin.ability.components.runtime.input.MovementArbiter;
import me.antir.abilityframework.builtin.ability.components.runtime.scratch.ItemAugmentState;
import me.antir.abilityframework.builtin.ability.data.item.AbilityAugmentExtension;
import me.antir.abilityframework.builtin.ability.data.item.AbilityGrantExtension;
import me.antir.abilityframework.builtin.ability.data.item.ItemAbilities;
import me.antir.abilityframework.builtin.ability.data.item.ItemAbilityExtension;
import me.antir.abilityframework.builtin.ability.data.item.ItemAugments;
import me.antir.abilityframework.builtin.ability.data.item.WornItems;
import me.antir.abilityframework.builtin.ability.systems.ItemAugmentSystems;
import me.antir.abilityframework.builtin.itemExtension.data.ItemExtensions;
import me.antir.abilityframework.builtin.ability.data.values.terms.MoveStateTerm;
import me.antir.abilityframework.builtin.ability.systems.GestureSystems;
import me.antir.abilityframework.builtin.ability.systems.InputArmSystems;
import me.antir.abilityframework.builtin.ability.systems.InputTakeoverSystems;
import me.antir.abilityframework.builtin.ability.systems.LoadoutSystems;
import me.antir.abilityframework.builtin.ability.systems.PressGateSystems;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Area;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructMotion;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Reservoir;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Structure;
import me.antir.abilityframework.builtin.ability.components.AbilityModsComponent;
import me.antir.abilityframework.builtin.ability.components.ValueOverridesComponent;
import me.antir.abilityframework.builtin.ability.data.program.AbilityCompiler;
import me.antir.abilityframework.builtin.ability.data.program.AbilityStates;
import me.antir.abilityframework.builtin.ability.data.actions.BuiltinActions;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.builtin.ability.data.keys.Keys;
import me.antir.abilityframework.builtin.ability.systems.AbilityDataSystems;
import me.antir.abilityframework.builtin.ability.systems.CasterSetupSystem;
import me.antir.abilityframework.builtin.ability.systems.CastableSystems;
import me.antir.abilityframework.builtin.ability.systems.AbilitySystems;
import me.antir.abilityframework.builtin.ability.systems.CastGateSystems;
import me.antir.abilityframework.builtin.ability.systems.AreaSystems;
import me.antir.abilityframework.builtin.ability.systems.ReservoirSystems;
import me.antir.abilityframework.builtin.ability.systems.ClaimSystems;
import me.antir.abilityframework.builtin.ability.systems.StructureSystems;
import me.antir.abilityframework.builtin.ability.systems.ConstructSystems;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.query.QueryResult;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;
import me.antir.abilityframework.builtin.ability.data.values.terms.ConfigTerm;
import me.antir.abilityframework.builtin.ability.data.values.terms.ConstructTerm;
import me.antir.abilityframework.builtin.ability.data.values.terms.TaskTerm;
import me.antir.abilityframework.builtin.ability.data.values.terms.DistanceTerm;
import me.antir.abilityframework.builtin.ability.data.values.terms.LevelTerm;
import me.antir.abilityframework.builtin.ability.data.values.terms.HeldTerm;
import me.antir.abilityframework.builtin.ability.data.values.terms.SummonTerm;
import me.antir.abilityframework.builtin.ability.data.values.terms.ChannelStrengthTerm;
import me.antir.abilityframework.builtin.ability.data.values.terms.ResistanceTerm;
import me.antir.abilityframework.builtin.ability.data.values.terms.ItemTerm;
import me.antir.abilityframework.builtin.ability.data.values.terms.AttributeTerm;
import me.antir.abilityframework.builtin.ability.data.values.terms.StatTerm;
import me.antir.abilityframework.builtin.ability.data.values.terms.ParkedTerm;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;
import me.antir.abilityframework.builtin.ability.components.markers.IMarker;
import me.antir.abilityframework.builtin.ability.data.marker.Lifetime;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerLifetime;
import me.antir.abilityframework.builtin.ability.components.markers.MarkerSuppression;
import me.antir.abilityframework.builtin.ability.components.markers.combat.Guard;
import me.antir.abilityframework.builtin.ability.components.markers.combat.Parry;
import me.antir.abilityframework.builtin.ability.components.markers.combat.Perilous;
import me.antir.abilityframework.builtin.ability.components.markers.combat.Stunned;
import me.antir.abilityframework.builtin.ability.components.markers.DynamicMarkers;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerCompiler;
import me.antir.abilityframework.builtin.ability.data.reaction.ReactionCompiler;
import me.antir.abilityframework.builtin.ability.data.asset.AbilityAsset;
import me.antir.abilityframework.builtin.ability.data.asset.AbilityModAsset;
import me.antir.abilityframework.builtin.ability.data.asset.BundleAsset;
import me.antir.abilityframework.builtin.ability.data.asset.InputPolicyAsset;
import me.antir.abilityframework.builtin.ability.data.registry.DefinitionsRegistry;
import me.antir.abilityframework.builtin.ability.data.registry.BundleRegistry;
import me.antir.abilityframework.builtin.ability.data.registry.InputPolicyRegistry;
import me.antir.abilityframework.builtin.ability.data.asset.ConstructAsset;
import me.antir.abilityframework.builtin.ability.data.asset.MarkerAsset;
import me.antir.abilityframework.builtin.ability.data.asset.ReactionAsset;
import me.antir.abilityframework.builtin.ability.data.constructEntity.ConstructEntityCompiler;
import me.antir.abilityframework.builtin.ability.data.values.terms.CauseTerm;
import me.antir.abilityframework.builtin.ability.data.values.terms.ChannelTerm;
import me.antir.abilityframework.builtin.ability.data.values.terms.FromTerm;
import me.antir.abilityframework.builtin.ability.data.values.terms.MarkerTerm;
import me.antir.abilityframework.builtin.ability.data.values.terms.ComponentTerm;
import me.antir.abilityframework.builtin.ability.data.values.terms.EffectTerm;
import me.antir.abilityframework.builtin.ability.data.values.terms.SourceTerm;
import me.antir.abilityframework.builtin.ability.data.values.terms.CooldownTerm;
import me.antir.abilityframework.builtin.ability.data.values.terms.SignalTerm;
import me.antir.abilityframework.builtin.ability.components.runtime.scratch.NativeGuardState;
import me.antir.abilityframework.builtin.ability.systems.CombatMarkerSystems;
import me.antir.abilityframework.builtin.ability.systems.NativeGuardSystem;
import me.antir.abilityframework.builtin.ability.systems.DynamicMarkerSystems;
import me.antir.abilityframework.builtin.ability.systems.ExperienceSystems;
import me.antir.abilityframework.builtin.ability.systems.StandingSystems;
import me.antir.abilityframework.builtin.ability.systems.AnimationSystems;
import me.antir.abilityframework.builtin.ability.data.loadout.LoadoutAsset;
import me.antir.abilityframework.builtin.ability.api.Huds;
import me.antir.abilityframework.builtin.ability.interactions.HudInteraction;
import me.antir.abilityframework.builtin.ability.interactions.PageInteraction;
import me.antir.abilityframework.builtin.ability.interactions.CastAbilityInteraction;
import me.antir.abilityframework.builtin.ability.interactions.FocusAbilityInteraction;
import me.antir.abilityframework.builtin.ability.interactions.CycleLoadoutInteraction;
import me.antir.abilityframework.builtin.ability.interactions.EquipAbilityInteraction;
import me.antir.abilityframework.builtin.ability.interactions.ModifierInteraction;
import me.antir.abilityframework.builtin.ability.interactions.SetLoadoutInteraction;
import me.antir.abilityframework.builtin.stance.StanceModule;
import me.antir.abilityframework.builtin.ability.data.loadout.LoadoutStanceFocus;
import me.antir.abilityframework.builtin.ability.interactions.LearnAbilityInteraction;
import me.antir.abilityframework.builtin.ability.interactions.UnequipAbilityInteraction;
import me.antir.abilityframework.builtin.ability.interactions.UnlearnAbilityInteraction;
import me.antir.abilityframework.builtin.ability.systems.MarkerSystems;

import java.util.Collection;
import java.util.Set;
import java.util.function.Supplier;

public final class AbilityModule  extends JavaPlugin
{
    private static AssetStore<String, AbilityAsset, IndexedLookupTableAssetMap<String, AbilityAsset>> abilityStore;
    private static AssetStore<String, AbilityModAsset, IndexedLookupTableAssetMap<String, AbilityModAsset>> abilityModStore;
    private static AssetStore<String, LoadoutAsset, IndexedLookupTableAssetMap<String, LoadoutAsset>> loadoutStore;
    private static AssetStore<String, MarkerAsset, IndexedLookupTableAssetMap<String, MarkerAsset>> markerStore;
    private static AssetStore<String, ReactionAsset, IndexedLookupTableAssetMap<String, ReactionAsset>> reactionStore;
    private static AssetStore<String, BundleAsset, IndexedLookupTableAssetMap<String, BundleAsset>> bundleStore;
    private static AssetStore<String, InputPolicyAsset, IndexedLookupTableAssetMap<String, InputPolicyAsset>> inputPolicyStore;
    private static AssetStore<String, ConstructAsset, IndexedLookupTableAssetMap<String, ConstructAsset>> constructStore;

    private ComponentType<EntityStore, AbilityStorageComponent> abilityStorageComponentType;
    private ComponentType<EntityStore, AbilityLoadoutComponent> abilityLoadoutComponentType;
    private ComponentType<EntityStore, AbilityCooldownsComponent> abilityCooldownsComponentType;
    private ComponentType<EntityStore, AbilityBlockingComponent> abilityBlockingComponentType;
    private ComponentType<EntityStore, AbilityUnlocksComponent> abilityUnlocksComponentType;
    private ComponentType<EntityStore, StandingWork> standingWorkComponentType;
    private ResourceType<EntityStore, CastQueue> castQueueResourceType;
    private ComponentType<EntityStore, AbilityCast> abilityCastComponentType;
    private ComponentType<EntityStore, AbilityCast> mobilityCastComponentType;
    private ComponentType<EntityStore, AbilityDataComponent> abilityDataComponentType;
    private ComponentType<EntityStore, AbilityRecordsComponent> abilityRecordsComponentType;
    private ComponentType<EntityStore, CastableViewComponent> castableViewComponentType;
    private ComponentType<EntityStore, ConstructEntity> constructEntityType;
    private ComponentType<EntityStore, ConstructMotion> constructMotionComponentType;
    private ComponentType<EntityStore, Area> areaComponentType;
    private ComponentType<EntityStore, Structure> structureComponentType;
    private ComponentType<EntityStore, Reservoir> reservoirComponentType;
    private ComponentType<EntityStore, AbilityRefs> abilityRefsComponentType;
    private ComponentType<EntityStore, InputState> inputStateComponentType;
    private ComponentType<EntityStore, MovementArbiter> movementArbiterComponentType;
    private ComponentType<EntityStore, AnimationSlots> animationSlotsComponentType;
    private ComponentType<EntityStore, ValueOverridesComponent> valueOverridesComponentType;
    private ComponentType<EntityStore, AbilityModsComponent> abilityModsComponentType;
    private ComponentType<EntityStore, DynamicMarkers> dynamicMarkersComponentType;
    private ComponentType<EntityStore, Parry> parryComponentType;
    private ComponentType<EntityStore, Perilous> perilousComponentType;
    private ComponentType<EntityStore, Guard> guardComponentType;
    private ComponentType<EntityStore, Stunned> stunnedComponentType;
    private ComponentType<EntityStore, NativeGuardState> nativeGuardStateComponentType;
    private ComponentType<EntityStore, NpcCastIntent> npcCastIntentComponentType;
    private ComponentType<EntityStore, CombatClock> combatClockComponentType;
    private ComponentType<EntityStore, CombatPhase> combatPhaseComponentType;
    private ComponentType<EntityStore, ItemAugmentState> itemAugmentStateComponentType;
    private ComponentType<EntityStore, MarkerSuppression> markerSuppressionType;
    private ComponentType<EntityStore, Summoned> summonedComponentType;
    private ComponentType<EntityStore, Summoner> summonerComponentType;

    // The three CastRequest stages, in run order. Groups so a host project can order against a stage.
    private SystemGroup<EntityStore> resolveCastGroup;
    private SystemGroup<EntityStore> gateCastGroup;
    private SystemGroup<EntityStore> observeCastGroup;

    private static AbilityModule instance;

    public AbilityModule(JavaPluginInit init)
    {
        super(init);

        instance = this;
    }

    public static AbilityModule get() {
        return instance;
    }

    @Override
    protected void setup()
    {
        // Order matters: terms, then keys (which install terms), then actions (whose compile step
        // resolves both) must all be in place before the first ability file compiles.
        registerTerms();
        registerRequirements();
        Keys.register();
        BuiltinActions.register();
        // Item extensions must register before any item file decodes. Armour registers here so the
        // engine's worn slots come first in walk order, ahead of host-added containers.
        ItemExtensions.register(AbilityAugmentExtension.class, AbilityAugmentExtension.KEYED_CODEC);
        ItemExtensions.register(AbilityGrantExtension.class, AbilityGrantExtension.KEYED_CODEC);
        ItemExtensions.register(ItemAbilityExtension.class, ItemAbilityExtension.KEYED_CODEC);
        WornItems.registerArmor();
        registerAssets();
        registerCommands(getCommandRegistry());
        registerEntityRegistry(getEntityStoreRegistry());
        registerEvents(getEventRegistry());
        registerInteractions(getCodecRegistry(Interaction.CODEC));
        CastSources.register(new InputSource());
        // Best-effort: a server without the NPC plugins loads without NPC casting.
        NpcAbilities.bootstrap();
        installStanceSeams();

        AbilityFrameworkPlugin.registerJoinHook(AbilityFrameworkPlugin.JOIN_ABILITY, this::onPlayerJoin);
    }

    /**
     * Installs the stance module's loadout-focus and input-latch seams.
     *
     * <p>Statics with no declared dependency: sub-plugins set up alphabetically, so {@code Ability}
     * runs before {@code Stance}. The seams are only read on a tick, after every module has set up.
     */
    private static void installStanceSeams()
    {
        StanceModule.setFocus(new LoadoutStanceFocus());
        // A key held while its binding changes fires the new binding by itself; the latch filters that echo.
        StanceModule.setPressGate(InputState::blocked);
        // So a stance claiming an unwatched key is caught at load.
        StanceModule.setWatchedKeys(InputState.WATCHED);
    }

    private void registerAssets()
    {
        // Bundles splice while the caller compiles, so they must load before abilities.
        bundleStore = AssetRegistry.register(HytaleAssetStore.builder(String.class, BundleAsset.class, new IndexedLookupTableAssetMap<>(BundleAsset[]::new))
                .setPath("Ability/Bundles")
                .setCodec(BundleAsset.MAP_CODEC)
                .setKeyFunction(BundleAsset::getId)
                .setReplaceOnRemove(BundleAsset::getUnknownFor)
                .build());

        // The compiler reads a move's input policy to declare the keys seeded at press time; a policy
        // loaded late silently leaves the move with no aim keys.
        inputPolicyStore = AssetRegistry.register(HytaleAssetStore.builder(String.class, InputPolicyAsset.class, new IndexedLookupTableAssetMap<>(InputPolicyAsset[]::new))
                .setPath("Ability/Inputs")
                .setCodec(InputPolicyAsset.MAP_CODEC)
                .setKeyFunction(InputPolicyAsset::getId)
                .setReplaceOnRemove(InputPolicyAsset::getUnknownFor)
                .build());

        // Mods are resolved while abilities compile, so they load first.
        abilityModStore = AssetRegistry.register(HytaleAssetStore.builder(String.class, AbilityModAsset.class, new IndexedLookupTableAssetMap<>(AbilityModAsset[]::new))
                .setPath("Ability/Mods")
                .setCodec(AbilityModAsset.MAP_CODEC)
                .setKeyFunction(AbilityModAsset::getId)
                .setReplaceOnRemove(AbilityModAsset::getUnknownFor)
                .build());

        abilityStore = AssetRegistry.register(HytaleAssetStore.builder(String.class, AbilityAsset.class, new IndexedLookupTableAssetMap<>(AbilityAsset[]::new))
                .setPath("Ability/Abilities")
                .setCodec(AbilityAsset.MAP_CODEC)
                .setKeyFunction(AbilityAsset::getId)
                .setReplaceOnRemove(AbilityAsset::getUnknownFor)
                .loadsAfter(AbilityModAsset.class, BundleAsset.class, InputPolicyAsset.class,
                    // Stat, cause and attribute refs resolve at link.
                    EntityStatType.class, DamageCause.class, EntityAttributeType.class,
                    // Effects, sounds and camera effects are interned by index at compile (survives hot
                    // reload). Particles are only validated, but validating an empty store flags every id.
                    EntityEffect.class, SoundEvent.class, CameraEffect.class, ParticleSystem.class,
                    // PlaceBlock resolves block names at compile. Block types are contained assets of
                    // their Item (which loads after BlockType); without this edge a block declared in the
                    // same mod pack as the ability fails to resolve while engine blocks still work.
                    Item.class,
                    // RunInteraction resolves a RootInteraction ref at link.
                    RootInteraction.class)
                .build());

        // Marker reactions are ordinary programs, so they need the same stores an ability does. Not
        // ordered against abilities: a Mark resolves its definition by interned name when it applies.
        markerStore = AssetRegistry.register(HytaleAssetStore.builder(String.class, MarkerAsset.class, new IndexedLookupTableAssetMap<>(MarkerAsset[]::new))
                .setPath("Ability/Markers")
                .setCodec(MarkerAsset.MAP_CODEC)
                .setKeyFunction(MarkerAsset::getId)
                .setReplaceOnRemove(MarkerAsset::getUnknownFor)
                .loadsAfter(EntityStatType.class, DamageCause.class, EntityAttributeType.class, EntityEffect.class,
                    SoundEvent.class, CameraEffect.class, ParticleSystem.class, Item.class, BundleAsset.class)
                .build());

        // Same compiler and load ordering as markers. A reaction file is carried by nobody and
        // applies to whoever satisfies its Who.
        reactionStore = AssetRegistry.register(HytaleAssetStore.builder(String.class, ReactionAsset.class, new IndexedLookupTableAssetMap<>(ReactionAsset[]::new))
                .setPath("Ability/Reactions")
                .setCodec(ReactionAsset.MAP_CODEC)
                .setKeyFunction(ReactionAsset::getId)
                .setReplaceOnRemove(ReactionAsset::getUnknownFor)
                .loadsAfter(EntityStatType.class, DamageCause.class, EntityAttributeType.class, EntityEffect.class,
                    SoundEvent.class, CameraEffect.class, ParticleSystem.class, Item.class, BundleAsset.class)
                .build());

        // Not ordered against abilities: a spawn resolves its construct by interned index when it
        // fires. The "Set" block's param slots are resolved at compile, which is why loading this
        // store relinks programs (onConstructsLoaded); a load edge would miss hot reloads.
        constructStore = AssetRegistry.register(HytaleAssetStore.builder(String.class, ConstructAsset.class, new IndexedLookupTableAssetMap<>(ConstructAsset[]::new))
                .setPath("Ability/Constructs")
                .setCodec(ConstructAsset.MAP_CODEC)
                .setKeyFunction(ConstructAsset::getId)
                .setReplaceOnRemove(ConstructAsset::getUnknownFor)
                .loadsAfter(EntityStatType.class, DamageCause.class, EntityAttributeType.class, EntityEffect.class,
                    SoundEvent.class, CameraEffect.class, ParticleSystem.class,
                    // Figure blocks resolve at compile and an unresolved one drops the figure. Needed for
                    // blocks declared in the same mod pack as the construct.
                    Item.class, BundleAsset.class)
                .build());

        // After abilities, so a bar's "Accepts" filter tests against compiled tags.
        loadoutStore = AssetRegistry.register(HytaleAssetStore.builder(String.class, LoadoutAsset.class, new IndexedLookupTableAssetMap<>(LoadoutAsset[]::new))
                .setPath("Ability/Loadouts")
                .setCodec(LoadoutAsset.MAP_CODEC)
                .setKeyFunction(LoadoutAsset::getId)
                .setReplaceOnRemove(LoadoutAsset::getUnknownFor)
                .loadsAfter(AbilityAsset.class)
                .build());
    }

    public void registerCommands(CommandRegistry commandRegistry)
    {
        commandRegistry.registerCommand(new AbilityCommands());
    }

    // ======================== TERM REGISTRATION ========================
    /**
     * The vocabulary a formula may name: fixed terms, and parameterised families whose members are
     * bound from authored text. For {@code Stat.Strength} the linker misses the exact table, splits at
     * the first dot, asks the {@code Stat} family to bind {@code Strength}, and caches the result
     * under the full name.
     */
    private void registerTerms()
    {
        // Stage.LEVEL: a value reading only this bakes; the lambda serves mixed formulas.
        registerTerm("Level", Stage.LEVEL, (ctx, target) -> ctx.getLevel());
        // Level.<Ability>: the level of a different ability. A construct subject hops to its owner.
        // The exact table is hit first, so bare "Level" still bakes.
        registerTerm("Level", LevelTerm.BINDER);
        registerTerm("Distance", DistanceTerm.INSTANCE);
        registerTerm("Stat", StatTerm.BINDER);
        registerTerm("Attribute", AttributeTerm.BINDER);
        // Live progress of whatever is parked (charge or a host mod's own parking instruction).
        registerTerm("Parked", ParkedTerm.BINDER);

        // The current loop member, as its source's interned id.
        registerTerm("Each", Stage.TICK, (ctx, target) -> ctx.element());

        // Marker.<Name>: presence and remaining time of an authored mark on the subject.
        registerTerm("Marker", MarkerTerm.BINDER);
        // Java components (AddComponent allow-list) and entity effects by id; both resolve at link.
        registerTerm("Component", ComponentTerm.BINDER);
        registerTerm("Effect", EffectTerm.BINDER);
        // The numbers of the event a reaction is running for; zero outside a reaction.
        registerTerm("Signal", SignalTerm.BINDER);
        // What the event was made of. Cause is a family (tree) test. From/Source read the ability
        // provenance stamped on the damage, which separates a cast's blow from a sword swing.
        registerTerm("Cause", CauseTerm.BINDER);
        registerTerm("From", FromTerm.BINDER);
        registerTerm("Source", SourceTerm.BINDER);
        // How the damage was delivered (the axis Cause does not cover).
        registerTerm("Channel", ChannelTerm.BINDER);
        registerTerm("Cooldown", CooldownTerm.BINDER);

        // The casting ability's stance index. TICK-staged because a move may change it then read it.
        // For gating, prefer the move's own "State" key; this is for formulas that scale by stance.
        registerTerm("State", Stage.TICK, (ctx, target) -> AbilityStates.of(ctx));

        // e.g. "Construct.Owned.#Blue_Orb", "Held.Controlled".
        registerTerm("Construct", ConstructTerm.BINDER);
        registerTerm("Held", HeldTerm.BINDER);
        // e.g. "Task.Construction.Depth < 4".
        registerTerm("Task", TaskTerm.BINDER);
        // Whether the previous instruction did anything. Only meaningful immediately after it.
        registerTerm("Worked", Stage.TICK, (ctx, target) -> ctx.worked ? 1.0f : 0.0f);
        // Server-owner config published through registerConfig.
        registerTerm("Config", ConfigTerm.BINDER);
        // Reads the persisted summon roster, unlike Held (session-local refs, empty after relog).
        // Also answers whether a kind has been tamed.
        registerTerm("Summon", SummonTerm.BINDER);

        // Inventory contents: lets a Require gate a TakeItem placed after the work.
        registerTerm("Item", ItemTerm.BINDER);

        // What a blow on a DamageChannel is worth (written by the striker's DamageProfile).
        registerTerm("Strength", ChannelStrengthTerm.BINDER);

        // Defence side of the same blow. Keys on cause where Strength keys on channel.
        registerTerm("Resist", ResistanceTerm.BINDER);

        // Movement state and press direction, from the same table gesture "Interaction" keys use.
        registerTerm("Moving", MoveStateTerm.MOVING);
        registerTerm("Dir", MoveStateTerm.DIRECTION);

        // Size of the last query result.
        registerTerm("Found", Stage.TICK, (ctx, target) -> {
            QueryResult result = ctx.cast().lastQuery;
            return result == null ? 0.0f : result.total();
        });
    }

    // ======================== UNLOCK REQUIREMENTS ========================
    /**
     * The built-in {@code Unlock} kinds. Other kinds (title, skill node, witness, host concepts) are
     * registered by the module that owns them through {@link #registerRequirement}, so disabling that
     * module yields an unknown-kind diagnostic rather than a link failure.
     *
     * <p>{@code AbilityLevel}, {@code AbilityUnlocked} and {@code AbilityData} are aliases still used by
     * authored skill trees and item wield gates.
     */
    private void registerRequirements()
    {
        registerRequirement("Ability", AbilityRequirement::compile);
        registerRequirement("Data", DataRequirement::compile);
        registerRequirement("Any", AnyRequirement::compile);
        registerRequirement("All", AllRequirement::compile);
        registerRequirement("Not", NotRequirement::compile);
        registerRequirement("Stat", StatRequirement::compile);
        registerRequirement("Attribute", AttributeRequirement::compile);

        // "Ability" covers both: a level implies the ability is known.
        registerRequirement("AbilityLevel", AbilityRequirement::compile);
        registerRequirement("AbilityUnlocked", AbilityRequirement::compile);
        registerRequirement("AbilityData", DataRequirement::compile);
    }

    /** Registers a requirement kind an {@code Unlock} block may name. Re-registering a key replaces it. */
    public static void registerRequirement(String key, AbilityVocabulary.RequirementBuilder builder) {
        AbilityVocabulary.registerRequirement(key, builder);
    }

    public static int registerTerm(String name, Term term) {
        return AbilityVocabulary.registerTerm(name, term);
    }

    public static int registerTerm(String name, Stage stage, Term.Fn fn) {
        return AbilityVocabulary.registerTerm(name, stage, fn);
    }

    /** Registers a term family whose members are bound from authored text (e.g. {@code Stat.X}). */
    public static void registerTerm(String name, Term.Binder binder) {
        AbilityVocabulary.registerTerm(name, binder);
    }

    /**
     * Publishes a config for {@code Config.<Name>.<Path>} to read.
     *
     * <ul>
     * <li>Paths resolve against the encoded document, so register the plugin's ROOT config to publish
     *     every section at once: {@code registerConfig("Arcane", ArcaneContentConfig.CODEC, cfg::get)}
     *     exposes {@code Config.Arcane.Clash.ScoreWeight}.</li>
     * <li>Cannot be automatic: the engine keeps a {@code Config}'s codec and a plugin's config list
     *     private.</li>
     * <li>Register before abilities compile; a path into an unpublished section is a link error.</li>
     * </ul>
     */
    public static void registerConfig(String name, BuilderCodec<?> codec, Supplier<?> live) {
        ConfigTerm.register(name, codec, live);
    }

    /**
     * Registers over a plugin's {@code Config} handle and returns it. Reading through the handle makes
     * a reload visible: a reload yields a new instance, which {@code ConfigTerm} notices and re-encodes.
     */
    public static <T> Config<T> registerConfig(String name, BuilderCodec<T> codec, Config<T> config)
    {
        ConfigTerm.register(name, codec, config::get);
        return config;
    }

    /** Drops cached config documents so an in-place edit (in-game editor) is seen on the next read. */
    public static void configChanged() {
        ConfigTerm.invalidate();
    }

    /**
     * Registers a custom UI page under one name in both the framework's table ({@code OpenPage}) and the
     * engine's ({@code OpenCustomUIInteraction}).
     *
     * <p>The factory takes no {@code InteractionContext}: a cast cannot build one with a command buffer,
     * which {@code InteractionManager} only fills during its own tick.
     *
     * @param tClass the page class, which the engine's codec map keys its registration by
     */
    public static void registerPage(PluginBase plugin, Class<?> tClass, String name,
                                    AbilityVocabulary.PageOpener opener)
    {
        AbilityVocabulary.registerPage(name, opener);
        OpenCustomUIInteraction.registerCustomPageSupplier(plugin, tClass, name,
            (ref, componentAccessor, playerRef, context) -> opener.create(ref, componentAccessor, playerRef));
    }

    /**
     * Registers a readout for the {@code Hud}/{@code HideHud} verbs and the {@code SetHud} interaction.
     * Call it in {@code setup}, so the {@code Hud} verb can validate names when abilities compile.
     *
     * @param name the id the HUD is reached by, which must be the same id the {@code CustomUIHud}
     *             reports, or a removal will not find what an add installed
     */
    public static void registerHud(String name, Huds.HudFactory factory) {
        AbilityVocabulary.registerHud(name, factory);
    }

    private void registerEntityRegistry(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        this.abilityStorageComponentType = entityRegistry.registerComponent(AbilityStorageComponent.class, "AbilityStorage", AbilityStorageComponent.CODEC);
        this.abilityLoadoutComponentType = entityRegistry.registerComponent(AbilityLoadoutComponent.class, "AbilityLoadout", AbilityLoadoutComponent.CODEC);
        // Components without a codec are session-local: casts, refs, input state, gestures and
        // anything else that describes "right now" must not survive a relog.
        this.abilityCastComponentType = entityRegistry.registerComponent(AbilityCast.class, AbilityCast::new);
        // The MOBILITY lane: the same class registered again. A component type is its index, so this is
        // a separate slot from the one above. Lanes cannot be data-declared (see CastLanes).
        this.mobilityCastComponentType = entityRegistry.registerComponent(AbilityCast.class, AbilityCast::new);
        // Persisted by key name, so interned ids may shift between sessions.
        this.abilityDataComponentType = entityRegistry.registerComponent(AbilityDataComponent.class, "AbilityData", AbilityDataComponent.CODEC);
        // Separate from AbilityData so the charge sweep does not visit record-only entities.
        this.abilityRecordsComponentType = entityRegistry.registerComponent(AbilityRecordsComponent.class, "AbilityRecords", AbilityRecordsComponent.CODEC);
        // The gate's last answer per slot and ability, for readouts that cannot probe.
        this.castableViewComponentType = entityRegistry.registerComponent(CastableViewComponent.class, CastableViewComponent::new);
        this.constructEntityType = entityRegistry.registerComponent(ConstructEntity.class, "ConstructEntity", ConstructEntity.CODEC);
        // Persisted except the anchor ref; the owner is found again through ConstructEntity.
        this.constructMotionComponentType = entityRegistry.registerComponent(ConstructMotion.class, "ConstructMotion", ConstructMotion.CODEC);
        // Own component so non-enclosing constructs stay out of the sweep. Occupants are not saved:
        // a restored area rediscovers them and re-fires enter hooks.
        this.areaComponentType = entityRegistry.registerComponent(Area.class, "Area", Area.CODEC);
        // Restart behaviour follows the structure's Restore policy: OnEnd collapses, Saved keeps its
        // ledger, Never stands without one. Only small structures save the (large) ledger.
        this.structureComponentType = entityRegistry.registerComponent(Structure.class, "Structure", Structure.CODEC);
        // Persisted so a Restore: Saved structure does not come back full.
        this.reservoirComponentType = entityRegistry.registerComponent(Reservoir.class, "Reservoir", Reservoir.CODEC);
        this.abilityRefsComponentType = entityRegistry.registerComponent(AbilityRefs.class, AbilityRefs::new);
        // All per-player key state in one column (bindings, release latch, handed-back keys, modifier,
        // open move page, button tap sequences).
        this.inputStateComponentType = entityRegistry.registerComponent(InputState.class, InputState::new);
        // What a movement change meant as an input: polled gestures, and a press on a key the game
        // also uses for movement waiting to learn which of the two it was. Never removed once attached.
        this.movementArbiterComponentType = entityRegistry.registerComponent(MovementArbiter.class, MovementArbiter::new);
        // Also tracks whether the client's first-person overlay was woken, a per-connection fact.
        this.animationSlotsComponentType = entityRegistry.registerComponent(AnimationSlots.class, AnimationSlots::new);
        // Keyed by ability name, not slot, so re-slotting finds the same row. Absent means nothing recovering.
        this.abilityCooldownsComponentType = entityRegistry.registerComponent(AbilityCooldownsComponent.class, "AbilityCooldowns", AbilityCooldownsComponent.CODEC);
        // Persisted so logging out does not clear a block. Timed rows save seconds left.
        this.abilityBlockingComponentType = entityRegistry.registerComponent(AbilityBlockingComponent.class, "AbilityBlocking", AbilityBlockingComponent.CODEC);
        // Pulses save seconds to the next beat and tasks seconds done, so offline time neither advances
        // nor refunds either. Pre-merge saves are folded in by StandingSystems.MigrateLegacy.
        this.standingWorkComponentType = entityRegistry.registerComponent(StandingWork.class, "StandingWork", StandingWork.CODEC);
        // Granted abilities still behind their Unlock gate; kept out of the library so "knows" keeps one meaning.
        this.abilityUnlocksComponentType = entityRegistry.registerComponent(AbilityUnlocksComponent.class, "AbilityUnlocks", AbilityUnlocksComponent.CODEC);
        this.castQueueResourceType = entityRegistry.registerResource(CastQueue.class, CastQueue::new);

        // Before any system joins them: getGroup() is read at registration.
        this.resolveCastGroup = entityRegistry.registerSystemGroup();
        this.gateCastGroup = entityRegistry.registerSystemGroup();
        this.observeCastGroup = entityRegistry.registerSystemGroup();

        entityRegistry.registerSystem(new AbilitySystems.Gather());
        entityRegistry.registerSystem(new AbilitySystems.Dispatch());
        entityRegistry.registerSystem(new AbilitySystems.Cast());
        CastGateSystems.register(entityRegistry);
        GestureSystems.register(entityRegistry);
        // Stops a key held while its binding changed from starting the new chain by itself
        // (RequireNewClick only guards a repeat of the same root).
        InputArmSystems.register(entityRegistry);
        // InteractionContext.forInteraction routes Ability2/Ability3 to the ability bench for a
        // non-empty hand; this hands those keys back to a held kit's own roots.
        InputTakeoverSystems.register(entityRegistry);
        entityRegistry.registerSystem(new LoadoutSystems.LayerFocus());
        AbilityDataSystems.register(entityRegistry);
        CastableSystems.register(entityRegistry);
        // After the cast lifecycle, so a lease held by a cast that ended this tick returns this tick.
        entityRegistry.registerSystem(new LoadoutSystems.Release());
        entityRegistry.registerSystem(new PressGateSystems.Settle());
        entityRegistry.registerSystem(new LoadoutSystems.ChargeFocus());
        entityRegistry.registerSystem(new ConstructSystems.Sweep());
        entityRegistry.registerSystem(new ConstructSystems.Tick());
        entityRegistry.registerSystem(new StructureSystems.Restore());
        entityRegistry.registerSystem(new StructureSystems.Tick());
        entityRegistry.registerSystem(new ClaimSystems.Break());
        // Release before Sweep, so an area removed this tick fires leave hooks before anything reads it.
        entityRegistry.registerSystem(new AreaSystems.Release());
        entityRegistry.registerSystem(new AreaSystems.Sweep());
        entityRegistry.registerSystem(new ReservoirSystems.Watch());
        StandingSystems.register(entityRegistry);
        AnimationSystems.register(entityRegistry);
        entityRegistry.registerSystem(new UnlockSystems.Sweep());
        entityRegistry.registerSystem(new StateGuardSystems.Sweep());
        // Registered as a marker with REACT only: the boundary hook must run (restored rows carry
        // seconds), but expiry and death-clearing are per row and the generic systems act per component.
        this.dynamicMarkersComponentType = registerMarker(entityRegistry, DynamicMarkers.class, "DynamicMarkers",
            DynamicMarkers.CODEC, Set.of(MarkerLifetime.REACT));
        DynamicMarkerSystems.register(entityRegistry);
        // Here, not beside ChargeFocus: its query names DynamicMarkers, which must exist at registration.
        entityRegistry.registerSystem(new LoadoutSystems.MarkFocus());
        this.parryComponentType = registerMarker(entityRegistry, Parry.class, "Parry", Parry.CODEC,
            Set.of(MarkerLifetime.REACT, MarkerLifetime.EXPIRE, MarkerLifetime.CLEAR_ON_DEATH, MarkerLifetime.PURGE_ON_LOAD));
        this.guardComponentType = registerMarker(entityRegistry, Guard.class, "Guard", Guard.CODEC,
            Set.of(MarkerLifetime.REACT, MarkerLifetime.CLEAR_ON_DEATH, MarkerLifetime.PURGE_ON_LOAD));
        // Worn by the attacker for one swing: marks which blows a defence may answer.
        this.perilousComponentType = registerMarker(entityRegistry, Perilous.class, "Perilous", Perilous.CODEC,
            Set.of(MarkerLifetime.REACT, MarkerLifetime.EXPIRE, MarkerLifetime.CLEAR_ON_DEATH, MarkerLifetime.PURGE_ON_LOAD));
        // The mark's hooks apply and remove the whole lockout. REINSTALL so a re-stun (which replaces
        // the mark) re-runs them and the effects, block row and NPC pause pick up the new duration.
        this.stunnedComponentType = registerMarker(entityRegistry, Stunned.class, "Stunned", Stunned.CODEC,
            Set.of(MarkerLifetime.REACT, MarkerLifetime.REINSTALL, MarkerLifetime.EXPIRE,
                MarkerLifetime.CLEAR_ON_DEATH, MarkerLifetime.PURGE_ON_LOAD));
        CombatMarkerSystems.register(entityRegistry);
        // Native Guard: the engine's block raising a real stance. Inert unless a host installs a
        // NativeGuardPolicy. Plain scratch component, not a mark, so the lifetime systems skip it.
        this.nativeGuardStateComponentType =
            entityRegistry.registerComponent(NativeGuardState.class, NativeGuardState::new);
        NativeGuardSystem.register(entityRegistry);
        // Not a marker: a ward must outlive the mark it vetoes, so the lifetime systems must not sweep it.
        this.markerSuppressionType = entityRegistry.registerComponent(MarkerSuppression.class, MarkerSuppression::new);
        this.summonedComponentType = entityRegistry.registerComponent(Summoned.class, "Summoned", Summoned.CODEC);
        // Presence tag so damage-path systems can query summoners (the roster itself is records).
        // No lifetime systems: placed and removed by SummonSystems.Tend and SummonTamingSystems.Sweep.
        this.summonerComponentType = registerMarker(entityRegistry, Summoner.class, Summoner::new, Set.of());
        // Must be at setup: a data type registered after entities start decoding misses their saved rows.
        SummonTames.register();
        entityRegistry.registerSystem(new SummonSystems.AttitudeLens());
        entityRegistry.registerSystem(new SummonSystems.Assist());
        entityRegistry.registerSystem(new SummonSystems.Tend());
        entityRegistry.registerSystem(new SummonSystems.Upkeep());
        entityRegistry.registerSystem(new SummonTamingSystems.KillTame());
        entityRegistry.registerSystem(new SummonTamingSystems.OwnerGuard());
        entityRegistry.registerSystem(new SummonTamingSystems.PackGuard());
        entityRegistry.registerSystem(new SummonTamingSystems.DefendOwner());
        entityRegistry.registerSystem(new SummonTamingSystems.Sweep());
        entityRegistry.registerSystem(new SummonTamingSystems.Fell());
        // In the engine's INSPECT group, so experience pays for damage that actually landed.
        ExperienceSystems.register(entityRegistry);
        // Saved as authored spellings and recompiled on load (runtime paths and tag masks are
        // first-seen ids). Derived rows (attribute, trait) are not saved and are regranted.
        this.valueOverridesComponentType = entityRegistry.registerComponent(ValueOverridesComponent.class, "ValueOverrides", ValueOverridesComponent.CODEC);
        this.abilityModsComponentType = entityRegistry.registerComponent(AbilityModsComponent.class, "AbilityMods", AbilityModsComponent.CODEC);
        // Session-local: the item grants it tracks are indefinite and never saved; the first sweep
        // after login rebuilds both.
        this.itemAugmentStateComponentType = entityRegistry.registerComponent(ItemAugmentState.class, ItemAugmentState::new);
        ItemAugmentSystems.register(entityRegistry);
        // Session-local: a role tree re-declares its kit on every spawn.
        this.npcCastIntentComponentType = entityRegistry.registerComponent(NpcCastIntent.class, NpcCastIntent::new);
        // Maintained by being read, not by a system.
        this.combatClockComponentType = entityRegistry.registerComponent(CombatClock.class, CombatClock::new);
        // One fight's latch, written by role actions only.
        this.combatPhaseComponentType = entityRegistry.registerComponent(CombatPhase.class, CombatPhase::new);
        entityRegistry.registerSystem(new NpcCastIntentSystem());
        // After every component it attaches is registered.
        entityRegistry.registerSystem(new CasterSetupSystem());
    }

    public void registerEvents(EventRegistry eventRegistry)
    {
        eventRegistry.register(LoadedAssetsEvent.class, BundleAsset.class, this::onBundlesLoaded);
        eventRegistry.register(LoadedAssetsEvent.class, InputPolicyAsset.class, this::onInputPoliciesLoaded);
        eventRegistry.register(LoadedAssetsEvent.class, ConstructAsset.class, this::onConstructsLoaded);
        eventRegistry.register(LoadedAssetsEvent.class, AbilityAsset.class, this::onAbilitiesLoaded);
        eventRegistry.register(LoadedAssetsEvent.class, AbilityModAsset.class, this::onAbilityModsLoaded);
        eventRegistry.register(LoadedAssetsEvent.class, LoadoutAsset.class, this::onLoadoutsLoaded);
        eventRegistry.register(LoadedAssetsEvent.class, MarkerAsset.class, this::onMarkersLoaded);
        eventRegistry.register(LoadedAssetsEvent.class, ReactionAsset.class, this::onReactionsLoaded);
        // Inline mods and abilities declared in item files. Order-independent of the ability store.
        ItemAugments.register(eventRegistry);
        ItemAbilities.register(eventRegistry);
    }

    /** Publishes the bundle table. Bundles are not compiled alone; they splice into their callers. */
    private void onBundlesLoaded(LoadedAssetsEvent<String, BundleAsset, IndexedLookupTableAssetMap<String, BundleAsset>> event)
    {
        bundlesLoaded = true;
        DefinitionsRegistry.BUNDLES.installFiles(assetsOf(event));
        BundleRegistry.install(DefinitionsRegistry.BUNDLES.all());
    }

    private void onInputPoliciesLoaded(LoadedAssetsEvent<String, InputPolicyAsset, IndexedLookupTableAssetMap<String, InputPolicyAsset>> event)
    {
        inputPoliciesLoaded = true;
        DefinitionsRegistry.INPUT_POLICIES.installFiles(assetsOf(event));
        InputPolicyRegistry.install(DefinitionsRegistry.INPUT_POLICIES.all());
    }

    /**
     * Every asset in the store. {@code getLoadedAssets()} is a per-pack delta, and each registry
     * replaces its whole table, so compiling the delta would drop every other pack. The full map also
     * makes a hot-reload deletion take effect.
     */
    private static <A extends JsonAsset<String>> Collection<A> assetsOf(
        LoadedAssetsEvent<String, A, ? extends AssetMap<String, A>> event)
    {
        return event.getAssetMap().getAssetMap().values();
    }

    /**
     * Recompiles every construct file. Constructs already in the world resolve their definition by
     * interned index every tick, so they pick up the new one; their stamped numbers survive.
     */
    private void onConstructsLoaded(LoadedAssetsEvent<String, ConstructAsset, IndexedLookupTableAssetMap<String, ConstructAsset>> event)
    {
        constructsLoaded = true;
        DefinitionsRegistry.CONSTRUCTS.installFiles(assetsOf(event));
        recompileConstructs();

        // A spawn's "Set" block resolves param names to slots from the construct definition at
        // compile; a program compiled before this file holds -1s and silently stamps nothing.
        // Relinking here covers both cold start and hot reload, which a load edge would not.
        relinkPrograms();
    }

    /**
     * Recompiles every program-bearing store against the current constructs. A store that has not
     * fired yet is skipped: compiling it would publish an empty table.
     */
    private static void relinkPrograms()
    {
        recompileAbilities();

        if (markersLoaded && markerStore != null)
            MarkerCompiler.compileAll(DefinitionsRegistry.MARKERS.all());

        if (reactionsLoaded && reactionStore != null)
            ReactionCompiler.compileAll(DefinitionsRegistry.REACTIONS.all());
    }

    /**
     * Recompiles every marker file. Live rows keep their old definition until re-resolved; a
     * persistent row relinks on its carrier's next load.
     */
    private void onMarkersLoaded(LoadedAssetsEvent<String, MarkerAsset, IndexedLookupTableAssetMap<String, MarkerAsset>> event)
    {
        markersLoaded = true;
        DefinitionsRegistry.MARKERS.installFiles(assetsOf(event));
        recompileMarkers();
    }

    /** Recompiles every reaction file; the index is the only reference, so a reload applies on the next hit. */
    private void onReactionsLoaded(LoadedAssetsEvent<String, ReactionAsset, IndexedLookupTableAssetMap<String, ReactionAsset>> event)
    {
        reactionsLoaded = true;
        DefinitionsRegistry.REACTIONS.installFiles(assetsOf(event));
        recompileReactions();
    }

    /** Bumps the generation; each loadout component notices on next touch and re-installs itself. */
    private void onLoadoutsLoaded(LoadedAssetsEvent<String, LoadoutAsset, IndexedLookupTableAssetMap<String, LoadoutAsset>> event)
    {
        ProgramRegistry.bumpGeneration();
    }

    /**
     * Recompiles every ability file. Wholesale because programs bake level tables and intern paths
     * against the assets present when they compiled.
     */
    private void onAbilitiesLoaded(LoadedAssetsEvent<String, AbilityAsset, IndexedLookupTableAssetMap<String, AbilityAsset>> event)
    {
        abilitiesLoaded = true;
        DefinitionsRegistry.ABILITIES.installFiles(assetsOf(event));
        AbilityCompiler.compileAll(DefinitionsRegistry.ABILITIES.all(), modAssets());
    }

    /** For a hot reload of mod files alone; at startup abilities have not loaded yet and this is a no-op. */
    private void onAbilityModsLoaded(LoadedAssetsEvent<String, AbilityModAsset, IndexedLookupTableAssetMap<String, AbilityModAsset>> event)
    {
        recompileAbilities();
    }

    /** Every mod file, plus the item and code declarations no file shadows. */
    private static Collection<AbilityModAsset> modAssets()
    {
        DefinitionsRegistry.MODS.installFiles(abilityModStore != null
            ? abilityModStore.getAssetMap().getAssetMap().values() : java.util.List.of());
        return DefinitionsRegistry.MODS.all();
    }

    // ======================== DEFINITIONS ========================
    /**
     * Whether each store has fired at least once. Until then a recompile is skipped: the engine
     * stores it interns against are not populated, and the load event picks the registration up.
     */
    private static volatile boolean abilitiesLoaded;
    private static volatile boolean constructsLoaded;
    private static volatile boolean markersLoaded;
    private static volatile boolean reactionsLoaded;
    private static volatile boolean bundlesLoaded;
    private static volatile boolean inputPoliciesLoaded;

    /**
     * Recompiles every ability (store and code table), for registrations that arrive after load.
     * A no-op before the first load; setup-time registrations are picked up when the store fires.
     */
    public static void recompileAbilities()
    {
        if (!abilitiesLoaded || abilityStore == null) return;
        AbilityCompiler.compileAll(DefinitionsRegistry.ABILITIES.all(), modAssets());
    }

    public static void recompileConstructs()
    {
        if (!constructsLoaded || constructStore == null) return;
        ConstructEntityCompiler.compileAll(DefinitionsRegistry.CONSTRUCTS.all());
        ProgramRegistry.bumpGeneration();
    }

    public static void recompileMarkers()
    {
        if (!markersLoaded || markerStore == null) return;
        MarkerCompiler.compileAll(DefinitionsRegistry.MARKERS.all());
        ProgramRegistry.bumpGeneration();
    }

    public static void recompileReactions()
    {
        if (!reactionsLoaded || reactionStore == null) return;
        ReactionCompiler.compileAll(DefinitionsRegistry.REACTIONS.all());
        ProgramRegistry.bumpGeneration();
    }

    /** Also recompiles abilities, since bundles only exist spliced into them. */
    public static void recompileBundles()
    {
        if (!bundlesLoaded || bundleStore == null) return;
        BundleRegistry.install(DefinitionsRegistry.BUNDLES.all());
        recompileAbilities();
    }

    public static void recompileInputPolicies()
    {
        if (!inputPoliciesLoaded || inputPolicyStore == null) return;
        InputPolicyRegistry.install(DefinitionsRegistry.INPUT_POLICIES.all());
    }

    public void registerInteractions(CodecMapRegistry.Assets<Interaction, ?> interactionRegistry)
    {
        interactionRegistry.register("CastAbility", CastAbilityInteraction.class, CastAbilityInteraction.CODEC);
        // Interaction.CODEC is one global map and other sub-plugins also claim "CastAbility",
        // "LearnAbility" and "UnlearnAbility" (last registration wins). "Cast", "CycleBar", "Learn"
        // and "Unlearn" are the ids that always reach this module.
        interactionRegistry.register("Cast", CastAbilityInteraction.class, CastAbilityInteraction.CODEC);
        // Holds a flag that re-points every other button; needs no Slot, Bar or Input.
        interactionRegistry.register("Modifier", ModifierInteraction.class, ModifierInteraction.CODEC);
        // Two-stage cast button; only assets that name it use it.
        interactionRegistry.register("Focus", FocusAbilityInteraction.class, FocusAbilityInteraction.CODEC);
        interactionRegistry.register("SetLoadout", SetLoadoutInteraction.class, SetLoadoutInteraction.CODEC);
        interactionRegistry.register("CycleBar", CycleLoadoutInteraction.class, CycleLoadoutInteraction.CODEC);
        interactionRegistry.register("LearnAbility", LearnAbilityInteraction.class, LearnAbilityInteraction.CODEC);
        interactionRegistry.register("UnlearnAbility", UnlearnAbilityInteraction.class, UnlearnAbilityInteraction.CODEC);
        interactionRegistry.register("Learn", LearnAbilityInteraction.class, LearnAbilityInteraction.CODEC);
        interactionRegistry.register("Unlearn", UnlearnAbilityInteraction.class, UnlearnAbilityInteraction.CODEC);
        interactionRegistry.register("EquipAbility", EquipAbilityInteraction.class, EquipAbilityInteraction.CODEC);
        interactionRegistry.register("UnequipAbility", UnequipAbilityInteraction.class, UnequipAbilityInteraction.CODEC);

        // Item-side twins of the Hud/HideHud and OpenPage/ClosePage ability verbs.
        interactionRegistry.register("SetHud", HudInteraction.class, HudInteraction.CODEC);
        interactionRegistry.register("OpenPage", PageInteraction.class, PageInteraction.CODEC);
        // Same class; the id implies "Close": true.
        interactionRegistry.register("ClosePage", PageInteraction.class, PageInteraction.CODEC);
    }

    /**
     * Settles pending unlocks on a joining player. The loadout is attached at spawn and installs its
     * authored bar layouts itself on read.
     */
    public void onPlayerJoin(Ref<EntityStore> ref, Store<EntityStore> store)
    {
        // Catches unlocks satisfied while offline, and gates newly added to moves, which no signal reports.
        Unlocking.settle(store, ref, store.getExternalData().getWorld().getTick());
    }

    // ======================== MARKER REGISTRATION ========================
    /**
     * Registers a session-local marker with its lifetime systems. Use this instead of raw
     * {@code registerComponent}. The lifetime comes from the mark's {@link Lifetime} annotation,
     * defaulting to {@link MarkerLifetime#SESSION}.
     */
    public static <M extends IMarker> ComponentType<EntityStore, M> registerMarker(
        ComponentRegistryProxy<EntityStore> entityRegistry, Class<M> markerClass, Supplier<M> factory)
    {
        Set<MarkerLifetime> declared = MarkerLifetime.getLifetime(markerClass);
        return registerMarker(entityRegistry, markerClass, factory, declared != null ? declared : MarkerLifetime.SESSION);
    }

    public static <M extends IMarker> ComponentType<EntityStore, M> registerMarker(
        ComponentRegistryProxy<EntityStore> entityRegistry, Class<M> markerClass, Supplier<M> factory, Set<MarkerLifetime> lifetime)
    {
        ComponentType<EntityStore, M> markerType = entityRegistry.registerComponent(markerClass, factory);
        MarkerSystems.install(entityRegistry, markerType, lifetime);
        AbilityVocabulary.registerComponent(markerClass.getSimpleName(), markerType, factory, null);
        return markerType;
    }

    /**
     * Registers a persisted marker, defaulting to {@link MarkerLifetime#PERSISTENT} (reaction hooks
     * only). A saved mark must not be expiry-swept (its tick is from an old session) or death-cleared;
     * whatever placed it owns removing it.
     */
    public static <M extends IMarker> ComponentType<EntityStore, M> registerMarker(
        ComponentRegistryProxy<EntityStore> entityRegistry, Class<M> markerClass, String persistId, BuilderCodec<M> codec)
    {
        Set<MarkerLifetime> declared = MarkerLifetime.getLifetime(markerClass);
        return registerMarker(entityRegistry, markerClass, persistId, codec, declared != null ? declared : MarkerLifetime.PERSISTENT);
    }

    public static <M extends IMarker> ComponentType<EntityStore, M> registerMarker(
        ComponentRegistryProxy<EntityStore> entityRegistry, Class<M> markerClass, String persistId, BuilderCodec<M> codec, Set<MarkerLifetime> lifetime)
    {
        ComponentType<EntityStore, M> markerType = entityRegistry.registerComponent(markerClass, persistId, codec);
        MarkerSystems.install(entityRegistry, markerType, lifetime);
        // Decoding an empty document applies the codec defaults. THREAD_LOCAL, not null:
        // BuilderCodec.afterDecodeAndValidate reads extraInfo.getValidationResults() unconditionally.
        AbilityVocabulary.registerComponent(markerClass.getSimpleName(), markerType,
            () -> codec.decode(new org.bson.BsonDocument(), ExtraInfo.THREAD_LOCAL.get()), codec);
        return markerType;
    }

    // ======================== ACCESSORS ========================
    public IndexedLookupTableAssetMap<String, AbilityAsset> getAbilityAssetMap() {
        return abilityStore != null ? abilityStore.getAssetMap() : null;
    }

    public IndexedLookupTableAssetMap<String, AbilityModAsset> getAbilityModAssetMap() {
        return abilityModStore != null ? abilityModStore.getAssetMap() : null;
    }

    public IndexedLookupTableAssetMap<String, LoadoutAsset> getLoadoutAssetMap() {
        return loadoutStore != null ? loadoutStore.getAssetMap() : null;
    }

    public IndexedLookupTableAssetMap<String, InputPolicyAsset> getInputPolicyAssetMap() {
        return inputPolicyStore != null ? inputPolicyStore.getAssetMap() : null;
    }

    public IndexedLookupTableAssetMap<String, BundleAsset> getBundleAssetMap() {
        return bundleStore != null ? bundleStore.getAssetMap() : null;
    }

    public IndexedLookupTableAssetMap<String, ConstructAsset> getConstructAssetMap() {
        return constructStore != null ? constructStore.getAssetMap() : null;
    }

    public IndexedLookupTableAssetMap<String, MarkerAsset> getMarkerAssetMap() {
        return markerStore != null ? markerStore.getAssetMap() : null;
    }

    public IndexedLookupTableAssetMap<String, ReactionAsset> getReactionAssetMap() {
        return reactionStore != null ? reactionStore.getAssetMap() : null;
    }

    public ComponentType<EntityStore, AbilityStorageComponent> getAbilityStorageComponentType() {
        return this.abilityStorageComponentType;
    }

    public ComponentType<EntityStore, AbilityCast> getAbilityCastComponentType() {
        return this.abilityCastComponentType;
    }

    /** The cast slot a {@link CastLanes} lane parks in; an unknown lane falls back to the main slot. */
    public ComponentType<EntityStore, AbilityCast> getCastComponentType(int lane) {
        return lane == CastLanes.MOBILITY ? this.mobilityCastComponentType : this.abilityCastComponentType;
    }

    public ComponentType<EntityStore, AbilityDataComponent> getAbilityDataComponentType() {
        return this.abilityDataComponentType;
    }

    public ComponentType<EntityStore, AbilityRecordsComponent> getAbilityRecordsComponentType() {
        return this.abilityRecordsComponentType;
    }

    public ComponentType<EntityStore, CastableViewComponent> getCastableViewComponentType() {
        return this.castableViewComponentType;
    }

    public ComponentType<EntityStore, AbilityLoadoutComponent> getAbilityLoadoutComponentType() {
        return this.abilityLoadoutComponentType;
    }

    public ComponentType<EntityStore, AbilityCooldownsComponent> getAbilityCooldownsComponentType() {
        return this.abilityCooldownsComponentType;
    }

    public ComponentType<EntityStore, AbilityUnlocksComponent> getAbilityUnlocksComponentType() {
        return this.abilityUnlocksComponentType;
    }

    public ComponentType<EntityStore, StandingWork> getStandingWorkComponentType() {
        return this.standingWorkComponentType;
    }

    public ComponentType<EntityStore, AbilityBlockingComponent> getAbilityBlockingComponentType() {
        return this.abilityBlockingComponentType;
    }

    public ResourceType<EntityStore, CastQueue> getCastQueueResourceType() {
        return this.castQueueResourceType;
    }

    public ComponentType<EntityStore, ConstructEntity> getConstructEntityType() {
        return this.constructEntityType;
    }

    public ComponentType<EntityStore, ConstructMotion> getConstructMotionComponentType() {
        return this.constructMotionComponentType;
    }

    public ComponentType<EntityStore, Area> getAreaComponentType() {
        return this.areaComponentType;
    }

    public ComponentType<EntityStore, Structure> getStructureComponentType() {
        return this.structureComponentType;
    }

    public ComponentType<EntityStore, Reservoir> getReservoirComponentType() {
        return this.reservoirComponentType;
    }

    public ComponentType<EntityStore, AbilityRefs> getAbilityRefsComponentType() {
        return this.abilityRefsComponentType;
    }

    public ComponentType<EntityStore, MarkerSuppression> getMarkerSuppressionType() {
        return this.markerSuppressionType;
    }

    public ComponentType<EntityStore, Summoned> getSummonedComponentType() {
        return this.summonedComponentType;
    }

    public ComponentType<EntityStore, Summoner> getSummonerComponentType() {
        return this.summonerComponentType;
    }

    public ComponentType<EntityStore, InputState> getInputStateComponentType() {
        return this.inputStateComponentType;
    }

    public ComponentType<EntityStore, MovementArbiter> getMovementArbiterComponentType() {
        return this.movementArbiterComponentType;
    }

    public ComponentType<EntityStore, AnimationSlots> getAnimationSlotsComponentType() {
        return this.animationSlotsComponentType;
    }

    public ComponentType<EntityStore, ValueOverridesComponent> getValueOverridesComponentType() {
        return this.valueOverridesComponentType;
    }

    public ComponentType<EntityStore, AbilityModsComponent> getAbilityModsComponentType() {
        return this.abilityModsComponentType;
    }

    public ComponentType<EntityStore, DynamicMarkers> getDynamicMarkersComponentType() {
        return this.dynamicMarkersComponentType;
    }

    public ComponentType<EntityStore, Parry> getParryComponentType() {
        return this.parryComponentType;
    }

    public ComponentType<EntityStore, Perilous> getPerilousComponentType() {
        return this.perilousComponentType;
    }

    public ComponentType<EntityStore, NpcCastIntent> getNpcCastIntentComponentType() {
        return this.npcCastIntentComponentType;
    }

    public ComponentType<EntityStore, CombatClock> getCombatClockComponentType() {
        return this.combatClockComponentType;
    }

    public ComponentType<EntityStore, CombatPhase> getCombatPhaseComponentType() {
        return this.combatPhaseComponentType;
    }

    public ComponentType<EntityStore, ItemAugmentState> getItemAugmentStateComponentType() {
        return this.itemAugmentStateComponentType;
    }

    public ComponentType<EntityStore, NativeGuardState> getNativeGuardStateComponentType() {
        return this.nativeGuardStateComponentType;
    }

    public ComponentType<EntityStore, Guard> getGuardComponentType() {
        return this.guardComponentType;
    }

    public ComponentType<EntityStore, Stunned> getStunnedComponentType() {
        return this.stunnedComponentType;
    }

    // ======================== CAST STAGES ========================
    /**
     * Systems that fill in or rewrite a {@link me.antir.abilityframework.builtin.ability.api.events.CastRequest}
     * (slot to ability, program substitution) before anything reads it.
     */
    public SystemGroup<EntityStore> getResolveCastGroup() {
        return this.resolveCastGroup;
    }

    /**
     * Systems that may refuse a cast through {@code CastRequest.deny} (costs, cooldowns, host gates).
     * {@code EventSystem}'s default {@code shouldProcessEvent} skips cancelled requests.
     */
    public SystemGroup<EntityStore> getGateCastGroup() {
        return this.gateCastGroup;
    }

    /**
     * Systems that observe and annotate the verdict without changing it. To see refused casts, override
     * {@code shouldProcessEvent}.
     */
    public SystemGroup<EntityStore> getObserveCastGroup() {
        return this.observeCastGroup;
    }
}
