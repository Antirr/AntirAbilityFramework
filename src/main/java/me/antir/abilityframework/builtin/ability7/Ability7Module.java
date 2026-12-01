package me.antir.abilityframework.builtin.ability7;

import com.hypixel.hytale.assetstore.AssetRegistry;
import com.hypixel.hytale.assetstore.event.LoadedAssetsEvent;
import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.event.EventRegistry;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.asset.HytaleAssetStore;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.Interaction;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import com.hypixel.hytale.server.core.util.Config;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.AbilityFrameworkPlugin;
import me.antir.abilityframework.builtin.ability7.asset.A7AbilityAsset;
import me.antir.abilityframework.builtin.ability7.asset.A7BundleAsset;
import me.antir.abilityframework.builtin.ability7.asset.A7EntityAsset;
import me.antir.abilityframework.builtin.ability7.asset.A7ModifierAsset;
import me.antir.abilityframework.builtin.ability7.command.Ability7Command;
import me.antir.abilityframework.builtin.ability7.component.AbilityProgress;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.component.CastState;
import me.antir.abilityframework.builtin.ability7.component.Owned;
import me.antir.abilityframework.builtin.ability7.component.OwnedParts;
import me.antir.abilityframework.builtin.ability7.component.OwnedRoster;
import me.antir.abilityframework.builtin.ability7.component.StatusSet;
import me.antir.abilityframework.builtin.ability7.core.Ability7Config;
import me.antir.abilityframework.builtin.ability7.core.progression.ProgressInteractions;
import me.antir.abilityframework.builtin.ability7.core.progression.ProgressSystems;
import me.antir.abilityframework.builtin.ability7.core.progression.ProgressTerms;
import me.antir.abilityframework.builtin.ability7.core.progression.Requirements;
import me.antir.abilityframework.builtin.ability7.core.progression.Unlocks;
import me.antir.abilityframework.builtin.ability7.core.status.combat.CombatStatuses;
import me.antir.abilityframework.builtin.ability7.op.BuiltinOps;
import me.antir.abilityframework.builtin.ability7.runtime.A7World;
import me.antir.abilityframework.builtin.ability7.shell.InputBinder;
import me.antir.abilityframework.builtin.ability7.shell.ShellCompiler;
import me.antir.abilityframework.builtin.ability7.shell.ShellInteractions;
import me.antir.abilityframework.builtin.ability7.system.Ability7Systems;

import java.util.concurrent.CompletableFuture;

/**
 * The fused ability framework (docs/fused-design.md), built beside gen-4 rather than on it.
 *
 * <ul>
 *     <li><b>Assets</b> (D7): four indexed stores under {@code Server/Ability7/} — Abilities, Modifiers,
 *     Entities, Bundles — with key-by-key {@code Parent} merging.</li>
 *     <li><b>Expressions</b> (D6): own RPN bytecode with names resolved at compile time and shape
 *     specialisation; {@code Config.<Key>} reads this module's config.</li>
 *     <li><b>Effects</b> (D3): hooks are keyed blocks of op pipelines; world writes go to sinks flushed in
 *     a fixed order.</li>
 *     <li><b>Casts</b> (D1, D2, D11): one server state machine; players drive it through a generated
 *     interaction shell, NPCs and commands call it directly.</li>
 *     <li><b>Modifiers</b> (D8): numeric bake per instance, structural resolve shared.</li>
 *     <li><b>Owned entities</b> (D9): one {@code Owned} component plus per-part components.</li>
 * </ul>
 */
public final class Ability7Module extends JavaPlugin
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    private static Ability7Module instance;

    private final Config<Ability7Config> config;

    public Ability7Module(JavaPluginInit init)
    {
        super(init);
        // withConfig must run before setup; files live in this sub-plugin's data directory.
        this.config = withConfig("config", Ability7Config.CODEC);
        instance = this;
    }

    public static Ability7Module get() {
        return instance;
    }

    /** Set once every asset store has loaded; reloads after that re-make the chains. */
    private volatile boolean started;

    /** Every chain the content can need, made now, before any world ticks (one batch). */
    @Override
    protected void start()
    {
        started = true;
        ShellCompiler.prewarmAsync();
    }

    @Override
    protected void setup()
    {
        Ability7.config = config::get;
        config.get().publish();
        LOGGER.atInfo().log("[ability7] trace logging: %s (/a7 debug)", config.get().debug());
        BuiltinOps.register(Ability7.extensions());
        Requirements.register(Ability7.extensions());
        ProgressTerms.register(Ability7.extensions());
        registerAssets();
        registerEntityStore(getEntityStoreRegistry());
        registerInteractions();
        registerEvents(getEventRegistry());
        getCommandRegistry().registerCommand(new Ability7Command());
        AbilityFrameworkPlugin.registerJoinHook(AbilityFrameworkPlugin.JOIN_LAST, this::onPlayerJoin);
    }

    private void registerAssets()
    {
        AssetRegistry.register(HytaleAssetStore.builder(A7AbilityAsset.class, new IndexedLookupTableAssetMap<>(A7AbilityAsset[]::new))
            .setPath(A7AbilityAsset.PATH)
            .setCodec(A7AbilityAsset.CODEC)
            .setKeyFunction(A7AbilityAsset::getId)
            .setReplaceOnRemove(A7AbilityAsset::getUnknownFor)
            .setExtension(".json")
            .build());
        AssetRegistry.register(HytaleAssetStore.builder(A7EntityAsset.class, new IndexedLookupTableAssetMap<>(A7EntityAsset[]::new))
            .setPath(A7EntityAsset.PATH)
            .setCodec(A7EntityAsset.CODEC)
            .setKeyFunction(A7EntityAsset::getId)
            .setReplaceOnRemove(A7EntityAsset::getUnknownFor)
            .setExtension(".json")
            .build());
        AssetRegistry.register(HytaleAssetStore.builder(A7ModifierAsset.class, new IndexedLookupTableAssetMap<>(A7ModifierAsset[]::new))
            .setPath(A7ModifierAsset.PATH)
            .setCodec(A7ModifierAsset.CODEC)
            .setKeyFunction(A7ModifierAsset::getId)
            .setReplaceOnRemove(A7ModifierAsset::getUnknownFor)
            .setExtension(".json")
            .build());
        AssetRegistry.register(HytaleAssetStore.builder(A7BundleAsset.class, new IndexedLookupTableAssetMap<>(A7BundleAsset[]::new))
            .setPath(A7BundleAsset.PATH)
            .setCodec(A7BundleAsset.CODEC)
            .setKeyFunction(A7BundleAsset::getId)
            .setReplaceOnRemove(A7BundleAsset::getUnknownFor)
            .setExtension(".json")
            .build());
    }

    private void registerEntityStore(ComponentRegistryProxy<EntityStore> registry)
    {
        // Persisted: what a caster knows (ids, levels, xp, vars, modifiers) survives a relog.
        Ability7.abilitySet = registry.registerComponent(AbilitySet.class, "A7AbilitySet", AbilitySet.CODEC);
        // Persisted, on every player: what they have witnessed, kept from before they learn anything.
        Ability7.progress = registry.registerComponent(AbilityProgress.class, "A7Progress", AbilityProgress.CODEC);
        // Session-only: a cast, an owned entity, a status never outlive the world they were made in.
        Ability7.castState = registry.registerComponent(CastState.class, CastState::new);
        // With codecs: a Persist entity (a domain barrier) is saved with its chunk; every other one carries NonSerialized.
        Ability7.owned = registry.registerComponent(Owned.class, "A7Owned", Owned.CODEC);
        Ability7.roster = registry.registerComponent(OwnedRoster.class, OwnedRoster::new);
        Ability7.timers = registry.registerComponent(OwnedParts.Timers.class, OwnedParts.Timers::new);
        Ability7.motion = registry.registerComponent(OwnedParts.Motion.class, OwnedParts.Motion::new);
        Ability7.area = registry.registerComponent(OwnedParts.Area.class, OwnedParts.Area::new);
        Ability7.pool = registry.registerComponent(OwnedParts.Pool.class, "A7Pool", OwnedParts.Pool.CODEC);
        Ability7.seals = registry.registerComponent(me.antir.abilityframework.builtin.ability7.component.Seals.class, me.antir.abilityframework.builtin.ability7.component.Seals::new);
        Ability7.status = registry.registerComponent(StatusSet.class, StatusSet::new);
        Ability7.world = registry.registerResource(A7World.class, A7World::new);
        // Typed statuses, each its own component type with its own lifecycle systems; plus Defend.
        CombatStatuses.register(registry);

        // Order matters: each declares AFTER the one before, and a dependency's target must already be registered.
        registry.registerSystem(new Ability7Systems.BakeSystem());
        registry.registerSystem(new Ability7Systems.CastTickSystem());
        registry.registerSystem(new Ability7Systems.OwnedLifecycleSystem());
        registry.registerSystem(new Ability7Systems.OwnedRemovalSystem());
        registry.registerSystem(new Ability7Systems.EverySystem());
        registry.registerSystem(new Ability7Systems.MotionSystem());
        registry.registerSystem(new Ability7Systems.AreaSystem());
        registry.registerSystem(new Ability7Systems.FlushSystem());
        registry.registerSystem(new Ability7Systems.SpawnProjectilesSystem());
        registry.registerSystem(new Ability7Systems.StatusSweepSystem());
        registry.registerSystem(new InputBinder());
        registry.registerSystem(new me.antir.abilityframework.builtin.ability7.system.GestureSystem());
        registry.registerSystem(new Ability7Systems.CastDamageSystem());
        me.antir.abilityframework.builtin.ability.systems.StructureSystems.carrier(Ability7Systems::structureCarrierEnded);

        // Progression: experience from hits and kills, then the per-player toasts, near-death watch and unlock sweep.
        registry.registerSystem(new ProgressSystems.Taken());
        registry.registerSystem(new ProgressSystems.Hits());
        registry.registerSystem(new ProgressSystems.Died());
        registry.registerSystem(new ProgressSystems.Kills());
        registry.registerSystem(new ProgressSystems.Tick());
    }

    /**
     * The shell's verbs. Prefixed {@code A7}: {@code Interaction.CODEC} is one process-wide map whose
     * register silently overwrites, and earlier generations are already in it.
     */
    private void registerInteractions()
    {
        var reg = getCodecRegistry(Interaction.CODEC);
        reg.register("A7Gate", ShellInteractions.Gate.class, ShellInteractions.Gate.CODEC);
        reg.register("A7Release", ShellInteractions.Release.class, ShellInteractions.Release.CODEC);
        reg.register("A7Cancel", ShellInteractions.Cancel.class, ShellInteractions.Cancel.CODEC);
        reg.register("A7Denied", ShellInteractions.Denied.class, ShellInteractions.Denied.CODEC);
        reg.register("A7Stop", ShellInteractions.Stop.class, ShellInteractions.Stop.CODEC);
        reg.register("A7TapProbe", ShellInteractions.TapProbe.class, ShellInteractions.TapProbe.CODEC);
        reg.register("A7Focus", ShellInteractions.Focus.class, ShellInteractions.Focus.CODEC);
        reg.register("A7Commit", ShellInteractions.Commit.class, ShellInteractions.Commit.CODEC);
        reg.register("A7CycleBar", ShellInteractions.CycleBar.class, ShellInteractions.CycleBar.CODEC);
        reg.register("A7UseBlock", ShellInteractions.UseBlock.class, ShellInteractions.UseBlock.CODEC);
        reg.register("A7UseEntity", ShellInteractions.UseEntity.class, ShellInteractions.UseEntity.CODEC);
        reg.register("A7UseLead", ShellInteractions.UseLead.class, ShellInteractions.UseLead.CODEC);
        reg.register("A7UseHarvest", ShellInteractions.UseHarvest.class, ShellInteractions.UseHarvest.CODEC);
        reg.register("A7Steer", ShellInteractions.Steer.class, ShellInteractions.Steer.CODEC);
        reg.register("A7Stage", ShellInteractions.Stage.class, ShellInteractions.Stage.CODEC);
        reg.register("A7Chain", ShellInteractions.Chain.class, ShellInteractions.Chain.CODEC);
        reg.register("A7Condition", ShellInteractions.Condition.class, ShellInteractions.Condition.CODEC);

        // Progression on an item's use.
        reg.register("A7Learn", ProgressInteractions.Learn.class, ProgressInteractions.Learn.CODEC);
        reg.register("A7GrantXp", ProgressInteractions.GrantXp.class, ProgressInteractions.GrantXp.CODEC);
        reg.register("A7Witness", ProgressInteractions.Witness.class, ProgressInteractions.Witness.CODEC);
        reg.register("A7Trigger", ProgressInteractions.Trigger.class, ProgressInteractions.Trigger.CODEC);
    }

    private void registerEvents(EventRegistry events)
    {
        events.register(LoadedAssetsEvent.class, A7AbilityAsset.class, this::onAbilities);
        events.register(LoadedAssetsEvent.class, A7EntityAsset.class, this::onEntities);
        events.register(LoadedAssetsEvent.class, A7ModifierAsset.class, this::onModifiers);
        events.register(LoadedAssetsEvent.class, A7BundleAsset.class, this::onBundles);
    }

    private void onAbilities(LoadedAssetsEvent<String, A7AbilityAsset, IndexedLookupTableAssetMap<String, A7AbilityAsset>> event) {
        invalidate("abilities");
    }

    private void onEntities(LoadedAssetsEvent<String, A7EntityAsset, IndexedLookupTableAssetMap<String, A7EntityAsset>> event) {
        invalidate("entities");
    }

    private void onModifiers(LoadedAssetsEvent<String, A7ModifierAsset, IndexedLookupTableAssetMap<String, A7ModifierAsset>> event) {
        invalidate("modifiers");
    }

    private void onBundles(LoadedAssetsEvent<String, A7BundleAsset, IndexedLookupTableAssetMap<String, A7BundleAsset>> event) {
        invalidate("bundles");
    }

    /** Anything reloaded: every compiled definition is stale, every set rebakes on its next tick. */
    private void invalidate(String what)
    {
        Ability7.definitions().invalidate();
        ShellCompiler.reset();
        // Before start() the stores are still loading; start() makes the chains once they all are.
        if (started) ShellCompiler.prewarmAsync();
        LOGGER.atInfo().log("[ability7] %s (re)loaded; definitions will recompile on use", what);
    }

    /**
     * A host mod re-published its values ({@code Ability7Config.host}) after its own config changed: everything baked
     * from the old numbers (a chant rung's length, the client chains timed by it) is made again.
     */
    public static void hostConfigChanged()
    {
        if (instance != null) instance.invalidate("host config");
    }

    /** Writes the live config back to its file (after a command changed it). */
    public CompletableFuture<Void> saveConfig() {
        return config.save();
    }

    public CompletableFuture<Void> reloadConfig()
    {
        return config.load().thenAccept(c ->
        {
            c.publish();
            invalidate("config");
        });
    }

    /**
     * On the world thread: sweep stale {@code ab:} bindings the persisted component may carry, give the
     * player their progress record, and teach whatever their record already earns (a gate added since
     * they last played).
     */
    private void onPlayerJoin(Ref<EntityStore> ref, Store<EntityStore> store)
    {
        InputBinder.sweep(store, ref);
        AbilitySet set = store.getComponent(ref, Ability7.abilitySetType());
        if (set != null && store.getComponent(ref, Ability7.castStateType()) == null) store.addComponent(ref, Ability7.castStateType(), new CastState());
        if (store.getComponent(ref, Ability7.progressType()) == null) store.addComponent(ref, Ability7.progressType(), new AbilityProgress());
        Unlocks.check(store, store, ref, null);
    }
}
