package me.antir.abilityframework.builtin.forge;

import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.event.EventRegistry;
import com.hypixel.hytale.server.core.command.system.CommandRegistry;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.Interaction;
import com.hypixel.hytale.server.core.plugin.registry.CodecMapRegistry;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import me.antir.abilityframework.builtin.forge.components.ForgeStationRegistry;
import me.antir.abilityframework.builtin.forge.data.item.ForgeDisplayData;
import me.antir.abilityframework.builtin.forge.data.item.ForgeProgress;
import me.antir.abilityframework.builtin.forge.data.item.HammerData;
import me.antir.abilityframework.builtin.forge.events.ForgeCompleteEvent;
import me.antir.abilityframework.builtin.forge.events.ForgeStrikeEvent;
import me.antir.abilityframework.builtin.forge.interactions.ForgeCollectInteraction;
import me.antir.abilityframework.builtin.forge.interactions.ForgePlaceInteraction;
import me.antir.abilityframework.builtin.forge.interactions.ForgeStrikeInteraction;
import me.antir.abilityframework.builtin.forge.systems.HammerDropResetSystem;
import me.antir.abilityframework.builtin.itemExtension.data.ItemExtensions;

public final class ForgingModule extends JavaPlugin
{
    /** Resources */
    private static ResourceType<EntityStore, ForgeStationRegistry> forgeStationsResourceType;

    private static ForgingModule instance;

    public ForgingModule(JavaPluginInit init)
    {
        super(init);
        instance = this;
    }

    public static ForgingModule get() {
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
    }

    public void registerAssets()
    {
    }

    public void registerCommands(CommandRegistry commandRegistry)
    {
    }

    public void registerEntityRegistry(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        /** Resources */
        forgeStationsResourceType = entityRegistry.registerResource(ForgeStationRegistry.class, ForgeStationRegistry::new);

        /** Events */
        entityRegistry.registerEntityEventType(ForgeStrikeEvent.class);
        entityRegistry.registerEntityEventType(ForgeCompleteEvent.class);

        /** Systems */
        entityRegistry.registerSystem(new HammerDropResetSystem());
    }

    public void registerEvents(EventRegistry eventRegistry)
    {
    }

    public void registerCodecs()
    {
        ItemExtensions.register(ForgeProgress.class, ForgeProgress.KEYED_CODEC);
        ItemExtensions.register(ForgeDisplayData.class, ForgeDisplayData.KEYED_CODEC);
        ItemExtensions.register(HammerData.class, HammerData.KEYED_CODEC);
    }

    public void registerInteractions(CodecMapRegistry.Assets<Interaction,?> interactionRegistry)
    {
        interactionRegistry
                .register("ForgePlace", ForgePlaceInteraction.class, ForgePlaceInteraction.CODEC)
                .register("ForgeStrike", ForgeStrikeInteraction.class, ForgeStrikeInteraction.CODEC)
                .register("ForgeCollect", ForgeCollectInteraction.class, ForgeCollectInteraction.CODEC);
    }

    /**
     * Resource Types
     */
    public static ResourceType<EntityStore, ForgeStationRegistry> getForgeStationsResourceType() {
        return forgeStationsResourceType;
    }
}
