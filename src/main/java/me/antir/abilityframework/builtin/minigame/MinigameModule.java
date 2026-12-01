package me.antir.abilityframework.builtin.minigame;

import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.event.EventRegistry;
import com.hypixel.hytale.server.core.command.system.CommandRegistry;
import com.hypixel.hytale.server.core.io.adapter.PacketAdapters;
import com.hypixel.hytale.server.core.io.adapter.PacketFilter;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.Interaction;
import com.hypixel.hytale.server.core.plugin.registry.CodecMapRegistry;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import me.antir.abilityframework.builtin.minigame.data.MinigameSession;
import me.antir.abilityframework.builtin.minigame.systems.MinigameDriverSystem;
import me.antir.abilityframework.builtin.minigame.systems.MinigameInputWatcher;

public class MinigameModule extends JavaPlugin
{
    private static ComponentType<EntityStore, MinigameSession> minigameSessionComponentType;

    private static MinigameModule instance;

    private PacketFilter inboundPacketFilter;

    public MinigameModule(JavaPluginInit init)
    {
        super(init);
        instance = this;
    }

    public static MinigameModule get() {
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

        // Read Ability1/2/3 presses straight off the inbound interaction packet, regardless of held item
        // or active loadout bar, and feed the running minigame (self-filters to active participants).
        inboundPacketFilter = PacketAdapters.registerInbound(new MinigameInputWatcher());
    }

    @Override
    protected void shutdown()
    {
        if (this.inboundPacketFilter != null)
        {
            PacketAdapters.deregisterInbound(this.inboundPacketFilter);
            this.inboundPacketFilter = null;
        }
    }

    public void registerAssets()
    {
    }

    public void registerCommands(CommandRegistry commandRegistry)
    {
    }

    public void registerEntityRegistry(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        /** Components */
        minigameSessionComponentType = entityRegistry.registerComponent(MinigameSession.class, MinigameSession::new);

        /** Systems */
        // Generic timing-minigame engine: advances runs, judges presses, resolves via MinigameRegistry.
        entityRegistry.registerSystem(new MinigameDriverSystem());
    }

    public void registerEvents(EventRegistry eventRegistry)
    {
    }

    public void registerCodecs()
    {
    }

    public void registerInteractions(CodecMapRegistry.Assets<Interaction,?> interactionRegistry)
    {
    }

    /**
     * Component Types
     */
    public static ComponentType<EntityStore, MinigameSession> getMinigameSessionType() {
        return minigameSessionComponentType;
    }
}
