package me.antir.abilityframework.builtin.minigame.systems;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.Packet;
import com.hypixel.hytale.protocol.packets.interaction.SyncInteractionChain;
import com.hypixel.hytale.protocol.packets.interaction.SyncInteractionChains;
import com.hypixel.hytale.server.core.io.PacketHandler;
import com.hypixel.hytale.server.core.io.adapter.PacketWatcher;
import com.hypixel.hytale.server.core.io.handlers.game.GamePacketHandler;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.minigame.api.MinigameApi;
import me.antir.abilityframework.builtin.minigame.data.MinigameInput;
import me.antir.abilityframework.builtin.minigame.data.MinigameSession;

import java.util.UUID;

/**
 * Reads ability-key presses straight off the inbound {@link SyncInteractionChains} packet (id 290) so a
 * timing minigame can capture Ability1/2/3 regardless of what the player is holding or which loadout bar
 * is active — sidestepping the item-interaction path the normal cast flow rides. Registered once,
 * globally, via {@code PacketAdapters.registerInbound}; it self-filters to players with a live run
 * ({@link MinigameApi#isActive}) so it costs nothing for everyone else.
 *
 * <p><b>Threading.</b> {@link #accept} fires on the Netty network thread. It resolves the player and the
 * pressed key there (cheap, immutable reads) but marshals the component write onto the world thread via
 * {@code world.execute} — the same discipline the engine's own packet handlers use.
 */
public final class MinigameInputWatcher implements PacketWatcher
{
    @Override
    public void accept(PacketHandler handler, Packet packet)
    {
        if (!(packet instanceof SyncInteractionChains chains)) return;
        if (!(handler instanceof GamePacketHandler gameHandler)) return;

        PlayerRef playerRef = gameHandler.getPlayerRef();
        UUID uuid = playerRef.getUuid();
        if (!MinigameApi.isActive(uuid)) return;

        for (SyncInteractionChain chain : chains.updates)
        {
            // Only the press-start of a chain — not every re-sync frame while held.
            if (!chain.initial) continue;
            MinigameInput input = MinigameInput.from(chain.interactionType);
            if (input == null) continue;

            Ref<EntityStore> ref = playerRef.getReference();
            if (ref == null || !ref.isValid()) return;
            Store<EntityStore> store = ref.getStore();
            store.getExternalData().getWorld().execute(() ->
            {
                if (!ref.isValid()) return;
                MinigameSession session = store.getComponent(ref, MinigameSession.getComponentType());
                if (session != null && session.isRunning()) session.recordPress(input);
            });
            return;   // one press per packet is enough for a per-round judge
        }
    }
}
