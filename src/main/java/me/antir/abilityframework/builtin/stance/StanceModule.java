package me.antir.abilityframework.builtin.stance;

import com.hypixel.hytale.assetstore.AssetMap;
import com.hypixel.hytale.assetstore.AssetRegistry;
import com.hypixel.hytale.assetstore.AssetStore;
import com.hypixel.hytale.assetstore.JsonAsset;
import com.hypixel.hytale.assetstore.event.LoadedAssetsEvent;
import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.event.EventRegistry;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.asset.HytaleAssetStore;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.Interaction;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import com.hypixel.hytale.server.core.plugin.registry.CodecMapRegistry;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.stance.command.StanceCommands;
import me.antir.abilityframework.builtin.stance.component.InteractionStance;
import me.antir.abilityframework.builtin.stance.data.InteractionStanceAsset;
import me.antir.abilityframework.builtin.stance.data.StanceRegistry;
import me.antir.abilityframework.builtin.stance.interaction.SetStanceInteraction;
import me.antir.abilityframework.builtin.stance.systems.StanceSystems;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collection;

/**
 * Stances — what an entity's keys do when the answer is not supposed to come from its hand — as a
 * sub-plugin of its own.
 *
 * <p>Standalone on purpose, the way the radial is. Stances grew up inside the ability module and
 * read that way: the component asked it for a component type, the asset asked it for a map, and the
 * reconcile reached straight into a loadout. None of that is anything a stance needs to BE a stance.
 * What it actually manipulates is {@code com.hypixel.hytale.server.core.modules.interaction.Interactions},
 * an engine component mapping an {@code InteractionType} to a root-interaction id, consulted before
 * the held item and network-synced so the client predicts the overridden chains normally. That is a
 * fact about the engine, not about abilities, and a mod that wants a crouch posture or a vehicle's
 * control scheme should not have to take an ability runtime with it.
 *
 * <p>The two things a stance genuinely cannot know are seams a host fills:
 *
 * <ul>
 *   <li>{@link StanceFocus} — where a stance parks an ability bar. The ability module installs one;
 *       without it, {@code Bar} in a stance file compiles and moves nothing.</li>
 *   <li>{@link StancePressGate} and {@link #setWatchedKeys} — whether a press is genuine, and which
 *       keys the host's input latch observes. Both are about an input latch this module does not
 *       own and is not entitled to assume exists.</li>
 * </ul>
 *
 * <p>Both are installed through STATICS rather than through an instance, because sub-plugins are
 * siblings resolved alphabetically and {@code Ability} sets up before {@code Stance} does. A seam
 * that needed this plugin to exist first would be a seam nobody could install.
 *
 * <p>There is exactly ONE writer of the engine's {@code Interactions} component in the whole
 * framework, and it is {@code StanceSystems}. That component is shared ground: two systems
 * reconciling the same key have no winner, and the symptom is a key that silently does nothing,
 * indistinguishable from an unmet requirement or a broken bind.
 *
 * @see StanceRegistry for the compiled table and the master switch
 * @see me.antir.abilityframework.builtin.stance.api.StanceApi for the door onto an entity's stance
 */
public final class StanceModule extends JavaPlugin
{
    private static StanceModule instance;

    private static AssetStore<String, InteractionStanceAsset, IndexedLookupTableAssetMap<String, InteractionStanceAsset>> stanceStore;

    /** Both seams are static and both are read on world threads; see the class note on load order. */
    private static volatile StanceFocus focus = StanceFocus.NONE;
    private static volatile StancePressGate pressGate = StancePressGate.OPEN;
    private static volatile InteractionType[] watchedKeys = InteractionType.VALUES;

    private ComponentType<EntityStore, InteractionStance> interactionStanceComponentType;

    public StanceModule(JavaPluginInit init)
    {
        super(init);

        instance = this;
    }

    public static StanceModule get() {
        return instance;
    }

    @Override
    protected void setup()
    {
        registerAssets();
        registerEntityRegistry(getEntityStoreRegistry());
        registerEvents(getEventRegistry());
        registerInteractions(getCodecRegistry(Interaction.CODEC));
        getCommandRegistry().registerCommand(new StanceCommands.StanceCommand());
    }

    // ======================== REGISTRATION ========================
    private void registerAssets()
    {
        // Which ROOT each key runs when the answer is not supposed to come from the hand. Depends on
        // nothing and is depended on by nothing at compile time: a stance is read at runtime by the
        // reconcile, never by any content compiler.
        stanceStore = AssetRegistry.register(HytaleAssetStore.builder(String.class, InteractionStanceAsset.class, new IndexedLookupTableAssetMap<>(InteractionStanceAsset[]::new))
                .setPath("Ability/Stances")
                .setCodec(InteractionStanceAsset.MAP_CODEC)
                .setKeyFunction(InteractionStanceAsset::getId)
                .setReplaceOnRemove(InteractionStanceAsset::getUnknownFor)
                .build());
    }

    private void registerEntityRegistry(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        this.interactionStanceComponentType =
            entityRegistry.registerComponent(InteractionStance.class, "InteractionStance", InteractionStance.CODEC);

        // The one writer of the engine's Interactions component, the equipment spoof that gives a
        // stance its own idle, and the unwind that runs when the component comes off.
        entityRegistry.registerSystem(new StanceSystems.Reconcile());
        entityRegistry.registerSystem(new StanceSystems.Visual());
        entityRegistry.registerSystem(new StanceSystems.Detach());
    }

    private void registerEvents(EventRegistry eventRegistry) {
        eventRegistry.register(LoadedAssetsEvent.class, InteractionStanceAsset.class, this::onStancesLoaded);
    }

    /** Enters, toggles or cycles a stance. Writes one string; {@code StanceSystems} does the rest. */
    private void registerInteractions(CodecMapRegistry.Assets<Interaction, ?> interactionRegistry) {
        interactionRegistry.register("SetStance", SetStanceInteraction.class, SetStanceInteraction.CODEC);
    }

    /**
     * Compiles the stances, and with them the two derived sets the reconcile owns keys by: which
     * inputs any stance claims, and which root ids any stance declares.
     *
     * <p>Published whole on every load, and read off the STORE rather than off the event, because
     * {@code getLoadedAssets()} is one pack's delta: compiling that alone would publish whichever
     * pack happened to load last and silently drop every other one. The map is also what makes a
     * removal land, which an accumulating copy of the delta would not.
     */
    private void onStancesLoaded(LoadedAssetsEvent<String, InteractionStanceAsset, IndexedLookupTableAssetMap<String, InteractionStanceAsset>> event)
    {
        StanceRegistry.install(assetsOf(event));
    }

    private static <A extends JsonAsset<String>> Collection<A> assetsOf(
        LoadedAssetsEvent<String, A, ? extends AssetMap<String, A>> event)
    {
        return event.getAssetMap().getAssetMap().values();
    }

    // ======================== SEAMS ========================
    /**
     * Installs where a stance parks an ability bar. Passing null restores "this host has no bars".
     *
     * <p>Safe from any plugin's setup, whatever the load order: the reconcile reads this on its
     * first tick, which is long after every module has set up.
     */
    public static void setFocus(@Nullable StanceFocus installed) {
        focus = installed != null ? installed : StanceFocus.NONE;
    }

    @Nonnull
    public static StanceFocus focus() {
        return focus;
    }

    /** Installs the echo guard on a stance press. Passing null lets every press through. */
    public static void setPressGate(@Nullable StancePressGate installed) {
        pressGate = installed != null ? installed : StancePressGate.OPEN;
    }

    @Nonnull
    public static StancePressGate pressGate() {
        return pressGate;
    }

    /**
     * The keys the host's input latch observes, which is what makes a stance claiming one WORK.
     *
     * <p>A key outside the latch's whitelist is not merely unlatched, it is permanently dead for any
     * interaction the latch guards: the gate compares a binding that was never observed against the
     * live root id, disagrees, and refuses every press in silence. {@link StanceRegistry} says so at
     * load time rather than leaving one key doing nothing forever with no log, and this is the list
     * it checks against.
     *
     * <p>Every key, by default. A host with no latch has nothing that can be dead, so warning about
     * one would be warning about its own absence.
     */
    public static void setWatchedKeys(@Nullable InteractionType[] keys) {
        watchedKeys = keys != null && keys.length > 0 ? keys.clone() : InteractionType.VALUES;
    }

    @Nonnull
    public static InteractionType[] watchedKeys() {
        return watchedKeys;
    }

    // ======================== LOOKUPS ========================
    /** Null until this module has set up, and on a server that does not run it at all. */
    @Nullable
    public static ComponentType<EntityStore, InteractionStance> componentType() {
        return instance != null ? instance.interactionStanceComponentType : null;
    }

    @Nullable
    public static IndexedLookupTableAssetMap<String, InteractionStanceAsset> stanceAssetMap() {
        return stanceStore != null ? stanceStore.getAssetMap() : null;
    }
}
