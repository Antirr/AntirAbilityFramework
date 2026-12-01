package me.antir.abilityframework;

import com.hypixel.hytale.assetstore.AssetRegistry;
import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.asset.HytaleAssetStore;
import com.hypixel.hytale.server.core.event.events.player.PlayerReadyEvent;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.Interaction;
import me.antir.abilityframework.builtin.ability3.component.Marker.DamageAmpMark;
import me.antir.abilityframework.builtin.itemExtension.data.ItemExtensions;
import me.antir.abilityframework.castbench.CastBench;
import me.antir.abilityframework.config.ConfigEditing;
import me.antir.abilityframework.config.command.AafConfigCommand;
import me.antir.abilityframework.components.FlightGrant;
import me.antir.abilityframework.components.MovementOverrides;
import me.antir.abilityframework.components.PendingAttach;
import me.antir.abilityframework.components.PulledBy;
import me.antir.abilityframework.components.RepelField;
import me.antir.abilityframework.data.combat.DamageChannel;
import me.antir.abilityframework.data.combat.DamageMetadataRegistry;
import me.antir.abilityframework.data.combat.DamageProfile;
import me.antir.abilityframework.data.combat.DamageComposition;
import me.antir.abilityframework.interactions.TypedDamageEntityInteraction;
import me.antir.abilityframework.systems.DamageCompositionSystem;
import me.antir.abilityframework.systems.FoldDamageModifiersSystem;
import me.antir.abilityframework.systems.ItemDamageMetadataSystem;
import me.antir.abilityframework.systems.DamageMitigationSystem;
import me.antir.abilityframework.systems.MovementSystems;
import me.antir.abilityframework.systems.PullSystems;
import me.antir.abilityframework.systems.RepelSystems;
import me.antir.abilityframework.data.combat.DamageModifiers;
import me.antir.abilityframework.data.combat.DamageTrace;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * Parent plugin of the ability framework. Every subsystem under {@code builtin/} is a real
 * SUB-PLUGIN: a plain {@link JavaPlugin} declared in the {@code SubPlugins} array of
 * {@code manifest.json} and loaded by the engine from this same jar and classloader, with its own
 * event registry, component registry proxy, command registry, data directory and enable/disable
 * switch. The engine injects a hard dependency on this plugin into each sub-manifest, so this
 * class's {@link #setup()} is guaranteed to run first and every module dies with it.
 *
 * <p>Modules are SIBLINGS of one another. The loader resolves each ready layer alphabetically by
 * {@code Group:Name}, so nothing may assume a particular order relative to another module unless it
 * declares a real {@code Dependencies} entry (SkillTrees does, on Ability3).
 *
 * <p>What is left here is only what all the modules share or what must exist before any of them
 * registers anything: the damage MetaKeys, the attacker-side amp marker, and the single
 * {@link PlayerReadyEvent} listener that drives per-module join work in a declared order.
 *
 * <p>See docs/ability-framework-design.md in the workspace.
 */
public class AbilityFrameworkPlugin extends JavaPlugin
{
    // ======================== JOIN ORDER ========================
    // Sub-plugins are siblings and the loader resolves each ready layer alphabetically, so join
    // order can NOT be read off the load order. It is declared here instead — this list is the
    // successor to the old hand-ordered module list and is the only place the sequence lives.
    public static final int JOIN_ABILITY = 5;
    public static final int JOIN_ABILITY3 = 10;
    public static final int JOIN_ABILITY2 = 20;
    public static final int JOIN_SKILL_TREES = 30;
    public static final int JOIN_ATTRIBUTES = 40;
    public static final int JOIN_ARCHETYPES = 50;
    public static final int JOIN_TITLES = 60;
    public static final int JOIN_ITEM_EXTENSIONS = 70;
    public static final int JOIN_EFFECT_EXTENSIONS = 80;
    public static final int JOIN_FORGING = 90;
    public static final int JOIN_MINIGAME = 100;
    /** Default for modules that do no join work; they run last and in an unspecified order. */
    public static final int JOIN_LAST = Integer.MAX_VALUE;

    private static ComponentType<EntityStore, DamageAmpMark> damageAmpMarkComponentType;
    private static ComponentType<EntityStore, DamageProfile> damageProfileComponentType;
    private static ComponentType<EntityStore, MovementOverrides> movementOverridesComponentType;
    private static ComponentType<EntityStore, FlightGrant> flightGrantComponentType;
    private static ComponentType<EntityStore, PulledBy> pulledByComponentType;
    private static ComponentType<EntityStore, RepelField> repelFieldComponentType;
    private static ResourceType<EntityStore, PendingAttach> pendingAttachResourceType;
    private static AbilityFrameworkPlugin instance;

    private static final List<JoinHook> joinHooks = new ArrayList<>();
    /** Immutable snapshot of {@link #joinHooks}, rebuilt on registration and read on the world thread. */
    private static volatile JoinHook[] orderedJoinHooks = new JoinHook[0];

    public static AbilityFrameworkPlugin get() {
        return instance;
    }

    public AbilityFrameworkPlugin(JavaPluginInit init)
    {
        super(init);
        instance = this;
    }

    @Override
    protected void setup()
    {
        // Register the DamageModifiers MetaKey before any Damage event can be built. This plugin sets
        // up ahead of every module (they depend on it), so this is the earliest safe point.
        DamageModifiers.init();
        // Same, for the /aaf debug per-hit pipeline ledger.
        DamageTrace.init();
        // Same, for the map a host project registers its damage descriptors into: an asset loaded by
        // any module may name one, so the table has to exist before the first module sets up.
        DamageMetadataRegistry.init();
        // Same again, for the per-hit damage-cause SET. Here rather than in a module because all
        // three of its sources live in different ones — an ability verb, an interaction, an item
        // extension — and a key registered by any of them would be a key the others had to wait for.
        DamageComposition.init();
        // The delivery axis, registered beside the cause axis and for the same reason: its writers
        // live in three different modules (an ability verb, an interaction, an item extension) and a
        // store registered by any one of them would be a store the other two had to wait for. This is
        // a DECLARATION of where the assets live, not a load, so being ahead of every module is safe.
        DamageChannel.init();
        AssetRegistry.register(HytaleAssetStore.builder(DamageChannel.class, new IndexedLookupTableAssetMap<>(DamageChannel[]::new))
            .setPath("Entity/DamageChannels")
            .setCodec(DamageChannel.CODEC)
            .setKeyFunction(DamageChannel::getId)
            .setReplaceOnRemove(DamageChannel::getUnknownFor)
            .setExtension(".json")
            .build());

        ComponentRegistryProxy<EntityStore> entityStore = getEntityStoreRegistry();
        // NOT a marker (the attacker-side damage amplifier), so a plain component registration. Stays
        // on the parent because content plugins resolve it statically at class-init time
        // (AbilityFrameworkPlugin.damageAmpMarkType()) and only the parent is guaranteed to precede them.
        damageAmpMarkComponentType = entityStore.registerComponent(DamageAmpMark.class, DamageAmpMark::new);

        // Attach-on-write dedup. A CommandBuffer cannot see its own pending adds, so two writers
        // landing on one entity in one tick would both queue an add and the second flush would take
        // the world thread with it. On the parent because the base itself attaches through it now,
        // and because a module owning it would make every other module's attaches depend on load
        // order — which, sub-plugins being siblings, is not something any of them may assume.
        pendingAttachResourceType = entityStore.registerResource(PendingAttach.class, PendingAttach::new);

        // The single writer of every entity's MovementSettings. On the parent for the reason this
        // whole table exists: it is shared by things that do not know about each other — an ability
        // bending speed while it charges, an attribute output, a limb debuff in a content plugin —
        // and a table owned by one of them would be a table the others had to depend on. Registering
        // it here also means a module may publish a bend from its own setup without ordering itself
        // against whoever it imagined owned movement.
        movementOverridesComponentType = entityStore.registerComponent(MovementOverrides.class, MovementOverrides::new);

        // The clock that ends timed bends, plus the two hooks that re-apply standing ones after the
        // engine has silently reset a player's MovementSettings — which it does on entity add and on
        // every model swap, telling nobody. See MovementSystems.
        entityStore.registerSystem(new MovementSystems.Expire());
        entityStore.registerSystem(new MovementSystems.Resync());
        entityStore.registerSystem(new MovementSystems.ModelResync());

        // Granted flight. Beside the override table because it writes the one MovementSettings field
        // that table deliberately does not model — a FlyMode enum has no numeric mode to compose — and
        // leaving it to a module would mean two owners of one struct. Session-only: the deadline is an
        // absolute world tick, and a login rebuilds movement settings from defaults anyway.
        flightGrantComponentType = entityStore.registerComponent(FlightGrant.class, FlightGrant::new);
        entityStore.registerSystem(new MovementSystems.Flight());

        // The pull claim, beside the other two for the same reason: it writes an entity's velocity
        // every tick for as long as it rides, and a seam with one owner is the only kind that can be
        // reasoned about. Here rather than in gen-4 because nothing about dragging a body toward a
        // point is an ability's business — a construct, an NPC brain or a command can all want one —
        // and a module owning it would make every other module's pull depend on load order.
        // Session-only: the clocks are seconds against a live world, and a claim restored from disk
        // is a drag toward an anchor that no longer means anything.
        pulledByComponentType = entityStore.registerComponent(PulledBy.class, PulledBy::new);
        entityStore.registerSystem(new PullSystems.Drag());

        // Pull's reverse, beside it for the same reason: a keep-out field writes velocity every tick.
        // Session-only; it lapses unless a pulse re-arms it.
        repelFieldComponentType = entityStore.registerComponent(RepelField.class, RepelField::new);
        entityStore.registerSystem(new RepelSystems.Field());

        // The one place an ability's tags, an interaction's tags and a held weapon's tags meet. It
        // sits between the engine's gather and filter groups, so every reduction system downstream
        // reads a hit whose set is already complete.
        entityStore.registerSystem(new DamageCompositionSystem());

        // And the far end of the same vocabulary: what the DEFENDER does not take, folded per part
        // rather than off the total, first thing in the filter group so every active defence
        // downstream reduces an already-resisted number instead of racing it.
        entityStore.registerSystem(new DamageMitigationSystem());

        // The accumulator's fold, and the held-weapon descriptor stamp that feeds it. On the parent
        // rather than in gen-3 (where both used to live) for the reason SystemDependency forces: an
        // ordering-only reference to a system THROWS at registration when the target is absent, so
        // every content system that says "before the fold" or "after the item stamp" — and JJH has a
        // dozen — would refuse to register the moment the Ability3 sub-plugin was switched off. The
        // damage pipeline is the framework's, so its anchors are too.
        //
        // Order matters here: ItemDamageMetadataSystem declares BEFORE the fold, and the engine
        // validates a dependency's target is already registered.
        entityStore.registerSystem(new FoldDamageModifiersSystem());
        entityStore.registerSystem(new ItemDamageMetadataSystem());

        // The per-entity half of the same vocabulary: how a FIGHTER's hits are typed and how many
        // events they land as. On the parent for the reason the key is — a stance in one module, a
        // trait in another and a title in a third all write it, and none of them may depend on the
        // others having loaded first.
        damageProfileComponentType = entityStore.registerComponent(DamageProfile.class, DamageProfile::new);

        // The tagged damage interaction, and the item extension a weapon carries its own tags in.
        // Both registered here for the same reason DamageComposition.KEY is: they are shared vocabulary,
        // not one module's, and sub-plugins have no guaranteed order relative to one another.
        getCodecRegistry(Interaction.CODEC).register(
                "TypedDamageEntity", TypedDamageEntityInteraction.class, TypedDamageEntityInteraction.CODEC);
        ItemExtensions.register(DamageComposition.class, DamageComposition.KEYED_CODEC);

        // Per-module player-join bootstrap: one global PlayerReadyEvent listener fans out to every
        // module's onPlayerJoin so each ensures its own persistent player components (AbilitySlots/
        // AbilityLoadout, EntityAttributeMap, ArchetypeComponent, TitleComponent, ...) in the declared
        // JOIN_* order. PlayerReadyEvent fires OFF the world thread, so the store mutations must be
        // marshalled onto it via world.execute.
        getEventRegistry().registerGlobal(PlayerReadyEvent.class, event ->
        {
            var ref = event.getPlayerRef();
            var store = ref.getStore();
            store.getExternalData().getWorld().execute(() ->
            {
                for (JoinHook hook : orderedJoinHooks) hook.fn().accept(ref, store);
            });
        });

        // The shared config editor: the permission every registered config defaults to, and the
        // command that opens it. On the parent rather than in a module because a host may run with
        // every module disabled and still have configs of its own to edit.
        ConfigEditing.registerPermission(ConfigEditing.DEFAULT_PERMISSION);
        getCommandRegistry().registerCommand(new AafConfigCommand());

        // /castbench: always-present vs toggled cast holder, for the ability redesign (fused-design.md D10).
        CastBench.register(entityStore, getCommandRegistry());
    }

    /**
     * Registers a module's join work at a declared position in the sequence. Called from each
     * module's own {@code setup()}; modules never register their own {@link PlayerReadyEvent}
     * listener, because sibling sub-plugins have no guaranteed relative load order.
     */
    public static synchronized void registerJoinHook(int order, BiConsumer<Ref<EntityStore>, Store<EntityStore>> fn)
    {
        joinHooks.add(new JoinHook(order, fn));
        joinHooks.sort(Comparator.comparingInt(JoinHook::order));
        orderedJoinHooks = joinHooks.toArray(JoinHook[]::new);
    }

    public static ComponentType<EntityStore, DamageAmpMark> damageAmpMarkType() {
        return damageAmpMarkComponentType;
    }

    /** The per-entity damage-typing table. Null before {@link #setup()}, which precedes every module. */
    public static ComponentType<EntityStore, DamageProfile> damageProfileType() {
        return damageProfileComponentType;
    }

    /** The movement-bend table's type. Null before {@link #setup()}, which precedes every module. */
    public static ComponentType<EntityStore, MovementOverrides> movementOverridesType() {
        return movementOverridesComponentType;
    }

    /** The granted-flight lease type. Null before {@link #setup()}, which precedes every module. */
    public static ComponentType<EntityStore, FlightGrant> flightGrantType() {
        return flightGrantComponentType;
    }

    /** The pull claim's type. Null before {@link #setup()}, which precedes every module. */
    public static ComponentType<EntityStore, PulledBy> pulledByType() {
        return pulledByComponentType;
    }

    public static ComponentType<EntityStore, RepelField> repelFieldType() {
        return repelFieldComponentType;
    }

    public static ResourceType<EntityStore, PendingAttach> pendingAttachType() {
        return pendingAttachResourceType;
    }

    private record JoinHook(int order, BiConsumer<Ref<EntityStore>, Store<EntityStore>> fn) {}
}
