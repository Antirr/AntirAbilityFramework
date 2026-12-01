package me.antir.abilityframework.builtin.titles;

import com.hypixel.hytale.assetstore.AssetRegistry;
import com.hypixel.hytale.assetstore.event.LoadedAssetsEvent;
import com.hypixel.hytale.assetstore.map.DefaultAssetMap;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.event.EventRegistry;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.asset.HytaleAssetStore;
import com.hypixel.hytale.server.core.command.system.CommandRegistry;
import com.hypixel.hytale.server.core.event.events.player.PlayerChatEvent;
import com.hypixel.hytale.server.core.event.events.player.PlayerDisconnectEvent;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.Interaction;
import com.hypixel.hytale.server.core.plugin.registry.CodecMapRegistry;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.Config;
import me.antir.abilityframework.AbilityFrameworkPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import me.antir.abilityframework.builtin.titles.api.TitleAPI;
import me.antir.abilityframework.commands.AntirCommands;
import me.antir.abilityframework.builtin.titles.components.RequirementProgressComponent;
import me.antir.abilityframework.builtin.titles.components.TitleComponent;
import me.antir.abilityframework.builtin.titles.config.TitleDisplayConfig;
import me.antir.abilityframework.builtin.titles.data.RuntimeTitleConfig;
import me.antir.abilityframework.builtin.titles.data.Title;
import me.antir.abilityframework.builtin.titles.data.TitleSynergy;
import me.antir.abilityframework.config.ConfigCategories;
import me.antir.abilityframework.config.ConfigDecor;
import me.antir.abilityframework.config.ConfigGroups;
import me.antir.abilityframework.config.ConfigSource;
import me.antir.abilityframework.builtin.titles.nameplate.NameplateFormatter;
import me.antir.abilityframework.builtin.titles.nameplate.NameplateService;
import me.antir.abilityframework.builtin.titles.nameplate.NameplateMessages;
import me.antir.abilityframework.builtin.titles.nameplate.NameplateText;
import me.antir.abilityframework.builtin.titles.nameplate.TitleNameplateContributor;
import me.antir.abilityframework.builtin.titles.nameplate.hologram.HologramCleanupSystem;
import me.antir.abilityframework.builtin.titles.nameplate.hologram.HologramNameplateRenderer;
import me.antir.abilityframework.builtin.titles.nameplate.hologram.NameplateHologramComponent;
import me.antir.abilityframework.builtin.titles.data.effect.EntityEffectEffect;
import me.antir.abilityframework.builtin.titles.data.effect.GrantItemEffect;
import me.antir.abilityframework.builtin.titles.data.effect.ITitleEffect;
import me.antir.abilityframework.builtin.titles.data.effect.StatModifierEffect;
import me.antir.abilityframework.builtin.titles.data.requirement.ActivityCountRequirement;
import me.antir.abilityframework.builtin.titles.data.requirement.AttributeRequirement;
import me.antir.abilityframework.builtin.titles.data.requirement.ITitleRequirement;
import me.antir.abilityframework.builtin.titles.data.requirement.KillCountRequirement;
import me.antir.abilityframework.builtin.titles.data.requirement.ObtainItemRequirement;
import me.antir.abilityframework.builtin.titles.data.requirement.TierProgressRequirement;
import me.antir.abilityframework.builtin.titles.tag.TagDefinition;
import me.antir.abilityframework.builtin.titles.interactions.GrantTitleInteraction;
import me.antir.abilityframework.builtin.titles.systems.TitleEquippedHandler;
import me.antir.abilityframework.builtin.titles.systems.TitleGrantedHandler;
import me.antir.abilityframework.builtin.attributes.systems.TitleAttributeCheck;
import me.antir.abilityframework.builtin.titles.systems.TitleKillCheck;
import me.antir.abilityframework.builtin.titles.nameplate.NameplateService;
import me.antir.abilityframework.builtin.titles.systems.TitleNameplateSystem;
import me.antir.abilityframework.builtin.titles.systems.TitleRemovedHandler;
import me.antir.abilityframework.builtin.titles.systems.TitleSynergyHandler;
import me.antir.abilityframework.builtin.titles.systems.TitleUnequippedHandler;
import me.antir.abilityframework.builtin.titles.unlock.TitleRequirement;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.concurrent.ConcurrentHashMap;

public class TitlesModule extends JavaPlugin
{
    private static TitlesModule instance;
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    private static ComponentType<EntityStore, TitleComponent> titleComponentType;
    private static ComponentType<EntityStore, RequirementProgressComponent> requirementProgressComponentType;

    /** Registered in constructor so preLoad() can load it before setup() runs. */
    private final Config<TitleDisplayConfig> displayConfig;
    /**
     * Persisted store of admin-created runtime titles.
     * Saved to {@code admin-titles.json} in the plugin data dir (world save).
     */
    private final Config<RuntimeTitleConfig> runtimeTitleConfig;

    /**
     * Maps player username → equipped title, as coloured segments.
     *
     * <p>Holds {@link NameplateText} rather than a plain name so chat can render the title in its
     * own colour. Colour is resolved once here, when the title changes, rather than on every chat
     * message. {@link NameplateText} is immutable, which matters because this is written from ECS
     * event threads and read from the async chat event thread.
     */
    private final ConcurrentHashMap<String, NameplateText> playerTitleCache = new ConcurrentHashMap<>();

    public TitlesModule(JavaPluginInit init)
    {
        super(init);
        // withConfig() must run before setup() (preLoad() then loads the file automatically), and the
        // constructor is the only window the engine allows. Files live in mods/me.antir_Titles/.
        this.displayConfig = withConfig("title-display", TitleDisplayConfig.CODEC);
        this.runtimeTitleConfig = withConfig("admin-titles", RuntimeTitleConfig.CODEC);

        instance = this;
    }

    public static TitlesModule get() {
        return instance;
    }

    @Override
    protected void setup()
    {
        registerAssets();
        registerCommands(getCommandRegistry());
        registerEntityRegistry(getEntityStoreRegistry());
        registerEvents(getEventRegistry());
        registerCodecs();
        registerInteractions(getCodecRegistry(Interaction.CODEC));
        // "Title" as an unlock requirement, so an ability, a skill-tree node or anything else built
        // on the unlock layer can gate on one. The kind belongs to this module rather than to the
        // ability package — see TitleRequirement — and registering it here is what a host stripping
        // titles takes away with it.
        TitleRequirement.register();
        AbilityFrameworkPlugin.registerJoinHook(AbilityFrameworkPlugin.JOIN_TITLES, this::onPlayerJoin);
        registerConfigSource();
    }

    /** The hub tile this module's settings live on. */
    private static final String TITLES_CATEGORY = "Titles";

    /**
     * Where that tile sorts.
     *
     * <p>High enough to follow a host's own subjects, low enough to stay ahead of a category nobody
     * dressed: the framework is a guest on somebody else's settings page, and titles are not the
     * first thing an operator of a game mode came looking for.
     */
    private static final int CATEGORY_ORDER = 50;

    /**
     * Offers {@code title-display.json} to the shared config editor, so it has a tile in
     * {@code /aafconfig} and in any host menu that renders the same views.
     *
     * <p>Only the DISPLAY config. {@code admin-titles.json} is a store of titles people made, not a
     * page of settings, and a raw-JSON editor over it would be a way to lose them.
     */
    private void registerConfigSource()
    {
        // Dressed here rather than left to the fallback: the hub draws a tile per category, and this
        // is the only one the framework files anything under, so without art it is the one dull tile
        // on a page of dressed ones.
        ConfigCategories.register(new ConfigCategories.Category(
                TITLES_CATEGORY, "Deco_Scroll", "#c79bffff", CATEGORY_ORDER));

        ConfigSource.builder("aaf.titles", TitleDisplayConfig.CODEC, displayConfig)
                .displayName("Titles")
                .fileName("title-display.json")
                .group(ConfigGroups.FRAMEWORK)
                .root("Titles", "Where an equipped title is shown: nameplates, chat, and how the "
                        + "hologram plates that carry multi-line names are built.")
                .decor(new ConfigDecor()
                {
                    @Override
                    public String group(@Nonnull String path) {
                        return ConfigGroups.FRAMEWORK;
                    }

                    @Nonnull
                    @Override
                    public String category(@Nonnull String path) {
                        return TITLES_CATEGORY;
                    }

                    @Nonnull
                    @Override
                    public String icon(@Nonnull String path) {
                        return "Deco_Scroll";
                    }

                    @Nonnull
                    @Override
                    public String accent(@Nonnull String path) {
                        return "#c79bffff";
                    }
                })
                .afterSave(TitlesModule::repaintNameplates)
                .register();
    }

    /**
     * Redraws every online nameplate after a display setting is saved.
     *
     * <p>Decoding into the live config fixes every future READ, but a nameplate is a picture painted
     * from an older one: nothing was going to ask for a repaint, so a format string changed in the
     * editor would have looked like a setting that did nothing until the next relog.
     */
    private static void repaintNameplates()
    {
        Universe universe = Universe.get();
        if (universe == null) return;

        universe.getPlayers().forEach(playerRef ->
        {
            World world = universe.getWorld(playerRef.getWorldUuid());
            if (world == null) return;

            world.execute(() ->
            {
                try
                {
                    Ref<EntityStore> ref = playerRef.getReference();
                    if (ref == null || !ref.isValid()) return;
                    NameplateService.get().refresh(world.getEntityStore().getStore(), ref);
                }
                catch (RuntimeException e)
                {
                    // One broken plate must not stop the sweep, and the config is already saved.
                    LOGGER.atWarning().withCause(e).log("Failed to refresh a nameplate after a config save");
                }
            });
        });
    }

    public void registerAssets()
    {
        AssetRegistry.register(HytaleAssetStore.builder(Title.class, new DefaultAssetMap<String, Title>())
                        .setPath("Titles")
                        .setCodec(Title.CODEC)
                        .setKeyFunction(Title::getId)
                        .setExtension(".json")
                        .build()
        );

        AssetRegistry.register(HytaleAssetStore.builder(TitleSynergy.class, new DefaultAssetMap<String, TitleSynergy>())
                        .setPath("TitleSynergies")
                        .setCodec(TitleSynergy.CODEC)
                        .setKeyFunction(TitleSynergy::getId)
                        .setExtension(".json")
                        .build()
        );

        // Optional Tag declarations: Server/Tags/*.json (DisplayName/Icon/Aliases). Tags work without
        // these — any string interns on first sight via Tag.of; a declaration just attaches display
        // metadata + aliases. declareAll() interns them into the shared Tag table on load/reload.
        AssetRegistry.register(HytaleAssetStore.builder(TagDefinition.class, new DefaultAssetMap<String, TagDefinition>())
                        .setPath("Tags")
                        .setCodec(TagDefinition.CODEC)
                        .setKeyFunction(TagDefinition::getId)
                        .setExtension(".json")
                        .build()
        );

        // unusre where these should go

        // --- Shared nameplate compositor: register the title line contributor.
        // Other plugins (ArcaneContent grade, SwordTaleOnline level) register their
        // own contributors against the same NameplateService.
        NameplateService.get().register(new TitleNameplateContributor());

        // Stack each contributor on its own line using mounted display entities. This is also what
        // makes a player's own nameplate visible in third person — the client hides the native one.
        TitleDisplayConfig cfg = displayConfig.get();
        if (cfg.isHologramNameplates())
        {
            HologramNameplateRenderer renderer = new HologramNameplateRenderer(
                    cfg.getHologramBaseHeight(), cfg.getHologramLineHeight(), cfg.isHologramNameplatesOnNpcs(),
                    cfg.isMultiLineNameplates(), cfg.isShowOwnNameplateToOwner());

            // These two cannot both hold: hiding a plate from its owner is only possible via the
            // engine nameplate, which is a single string. Say so rather than silently ignoring one.
            if (renderer.multiLineSuppressed())
            {
                LOGGER.atWarning().log("title-display.json: MultiLineNameplates is on but "
                        + "ShowOwnNameplateToOwner is off — players fall back to the single-line engine "
                        + "nameplate, because holograms cannot be hidden from their own owner.");
            }

            NameplateService.get().setRenderer(renderer);
        }

        // --- Load persisted admin-created titles into the live runtime map ---
        for (Title savedTitle : runtimeTitleConfig.get().titles)
        {
            TitleAPI.registerRuntimeTitle(savedTitle);
        }
        LOGGER.atInfo().log("Loaded " + runtimeTitleConfig.get().titles.size() + " admin-created title(s)");
    }

    public void registerCommands(CommandRegistry commandRegistry)
    {
        commandRegistry.registerCommand(new AntirCommands());
    }

    public void registerEntityRegistry(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        /** Components */
        titleComponentType = entityRegistry.registerComponent(TitleComponent.class, "TitleComponent", TitleComponent.CODEC);
        requirementProgressComponentType = entityRegistry.registerComponent(RequirementProgressComponent.class, "RequirementProgressComponent", RequirementProgressComponent.CODEC);

        // Marks a nameplate hologram line. Registered without a codec on purpose — holograms are
        // transient display entities and must never be written to a save.
        NameplateHologramComponent.setComponentType(entityRegistry.registerComponent(
                NameplateHologramComponent.class, NameplateHologramComponent::new));

        /** Systems */
        entityRegistry.registerSystem(new HologramCleanupSystem());
        entityRegistry.registerSystem(new TitleGrantedHandler());
        entityRegistry.registerSystem(new TitleRemovedHandler());
        entityRegistry.registerSystem(new TitleEquippedHandler());
        entityRegistry.registerSystem(new TitleUnequippedHandler());
        entityRegistry.registerSystem(new TitleSynergyHandler());
        entityRegistry.registerSystem(new TitleNameplateSystem());
        entityRegistry.registerSystem(new TitleKillCheck());
        // Reacts to AttributeChangedEvent; lives here (not AttributesModule) so TitleComponent —
        // its query target — is already registered when the engine validates the system.
        entityRegistry.registerSystem(new TitleAttributeCheck());
    }

    public void onPlayerJoin(Ref<EntityStore> ref, Store<EntityStore> store)
    {
        TitleComponent titles = store.ensureAndGetComponent(ref, TitleComponent.getComponentType());
        store.ensureAndGetComponent(ref, RequirementProgressComponent.getComponentType());

        // Apply the server-wide default slot count if the component is still at the
        // hardcoded default (1). Explicit per-player overrides set above 1 are preserved.
        int configDefault = displayConfig.get().getDefaultMaxEquippedTitles();
        if (titles.getMaxEquippedTitles() == 1 && configDefault > 1)
        {
            titles.setMaxEquippedTitles(configDefault);
        }

        PlayerRef playerRef = store.getComponent(ref, PlayerRef.getComponentType());
        if (playerRef == null) return;

        // Pass the asset, not just its name, so the cached title keeps its accent colour for chat.
        updatePlayerTitle(playerRef.getUsername(), TitleNameplateContributor.resolveFirstEquipped(titles));

        // Compose the nameplate through the shared service (title + any grade/level
        // lines registered by other plugins). The service honours ShowInNameplate.
        NameplateService.get().refresh(store, ref);
    }

    public void registerEvents(EventRegistry eventRegistry)
    {
        // PlayerDisconnectEvent is IEvent<Void> → simple register
        eventRegistry.register(PlayerDisconnectEvent.class, event -> clearPlayerTitle(event.getPlayerRef().getUsername()));

        // --- Chat title prefix (registerGlobal = fire for all senders) ---
        eventRegistry.registerGlobal(PlayerChatEvent.class, event ->
        {
            if (!displayConfig.get().isShowInChat()) return;
            NameplateText title = playerTitleCache.get(event.getSender().getUsername());
            if (title == null || title.isBlank()) return;

            // Built as a flat list of coloured children rather than filling the
            // "server.chat.playerMessage" translation, because a Message passed as a translation
            // PARAM loses its colour — verified in game. Only direct children of the sent message
            // keep theirs. The translation is just "{username}: {message}", so reproducing it here
            // costs nothing but the localised separator.
            java.util.List<Message> prefix =
                    displayConfig.get().chatPrefixParts(NameplateMessages.toMessages(title));

            event.setFormatter((chatSender, content) ->
            {
                java.util.List<Message> parts = new java.util.ArrayList<>(prefix.size() + 3);
                parts.addAll(prefix);
                parts.add(Message.raw(chatSender.getUsername()));
                parts.add(Message.raw(": "));
                parts.add(Message.raw(content));
                return Message.empty().insertAll(parts);
            });
        });

        eventRegistry.register(LoadedAssetsEvent.class, TagDefinition.class, this::onTagsLoaded);

        // --- Build registry indices (must run after asset stores have loaded) ---
        Title.buildRegistry();
    }

    public void registerCodecs()
    {
        ITitleEffect.CODEC
                .register("StatModifier",  StatModifierEffect.class,  StatModifierEffect.CODEC)
                .register("EntityEffect",  EntityEffectEffect.class,  EntityEffectEffect.CODEC)
                .register("GrantItem",     GrantItemEffect.class,     GrantItemEffect.CODEC);

        ITitleRequirement.CODEC
                .register("KillCount",     KillCountRequirement.class,    KillCountRequirement.CODEC)
                .register("TierProgress",  TierProgressRequirement.class,  TierProgressRequirement.CODEC)
                .register("ObtainItem",    ObtainItemRequirement.class,    ObtainItemRequirement.CODEC)
                .register("ActivityCount", ActivityCountRequirement.class, ActivityCountRequirement.CODEC)
                .register("Attribute",     AttributeRequirement.class,     AttributeRequirement.CODEC);
    }

    public void registerInteractions(CodecMapRegistry.Assets<Interaction,?> interactionRegistry)
    {
        interactionRegistry.register("GrantTitle", GrantTitleInteraction.class, GrantTitleInteraction.CODEC);
    }

    /** Configs */
    public TitleDisplayConfig getDisplayConfig() {
        return displayConfig.get();
    }

    /** ComponentTypes */
    public static ComponentType<EntityStore, TitleComponent> getTitleComponentType() {
        return titleComponentType;
    }

    public static ComponentType<EntityStore, RequirementProgressComponent> getRequirementProgressComponentType() {
        return requirementProgressComponentType;
    }

    /**
     * Persists a newly-created runtime title to the world save so it survives restarts.
     * Call after {@link TitleAPI#registerRuntimeTitle} to write through to disk.
     */
    public void persistRuntimeTitle(@Nonnull Title title)
    {
        RuntimeTitleConfig config = runtimeTitleConfig.get();
        config.titles.removeIf(existing -> existing.getId().equals(title.getId()));
        config.titles.add(title);
        runtimeTitleConfig.save();
    }

    /**
     * Removes a runtime title from disk persistence.
     * Call after {@link TitleAPI#unregisterRuntimeTitle} to write through to disk.
     */
    public void unpersistRuntimeTitle(@Nonnull String titleId)
    {
        RuntimeTitleConfig config = runtimeTitleConfig.get();
        config.titles.removeIf(existing -> existing.getId().equals(titleId));
        runtimeTitleConfig.save();
    }

    /** Interns declared {@link TagDefinition} assets (metadata + aliases) into the Tag table on (re)load. */
    private void onTagsLoaded(LoadedAssetsEvent<String, TagDefinition, DefaultAssetMap<String, TagDefinition>> event)
    {
        int declared = TagDefinition.declareAll();
        if (declared > 0) LOGGER.atInfo().log("Declared " + declared + " tag(s) from Tags/*.json");
    }

    /**
     * Caches a title by display name. Any colour markup in {@code titleName} is honoured, but with
     * no {@link Title} to consult there is no accent colour to fall back on — prefer
     * {@link #updatePlayerTitle(String, Title)} when the asset is available.
     */
    public void updatePlayerTitle(String username, @Nullable String titleName)
    {
        if (titleName == null || titleName.isEmpty()) playerTitleCache.remove(username);
        else playerTitleCache.put(username, NameplateFormatter.parse(titleName));
    }

    /**
     * Caches a title from its asset, so the chat prefix picks up the same accent colour the
     * nameplate composition uses.
     */
    /** Drops a player's cached title, e.g. on disconnect. */
    public void clearPlayerTitle(String username)
    {
        playerTitleCache.remove(username);
    }

    public void updatePlayerTitle(String username, @Nullable Title title)
    {
        if (title == null)
        {
            playerTitleCache.remove(username);
            return;
        }

        NameplateText coloured = TitleNameplateContributor.coloured(title);
        if (coloured.isBlank()) playerTitleCache.remove(username);
        else playerTitleCache.put(username, coloured);
    }
}
