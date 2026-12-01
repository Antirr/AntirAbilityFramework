package me.antir.abilityframework.builtin.forge.data;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.forge.components.ForgeStationRegistry;
import me.antir.abilityframework.builtin.forge.data.item.ForgeProgress;
import me.antir.abilityframework.builtin.forge.data.item.HammerData;
import org.joml.Vector3i;

import javax.annotation.Nullable;

/**
 * a session-only per-world station registry, and the {@link ForgeProgress}/{@link HammerData} item extensions.
 * The {@code Forge} interaction codecs and the {@code /aaf forge} command are wired from the host plugin's
 * setup. The forge core never imports the ability layer — progression hooks in through the
 * {@code ForgeStrikeEvent}/{@code ForgeCompleteEvent} ECS events fired on the striking player, and
 * collect-time yields through {@link #setCollectResolver}.
 */
public final class ForgeContent
{
    @Nullable
    private static volatile ForgeCollectResolver collectResolver;

    private ForgeContent() {}

    /** The host's completed-collect override, or null for the stock deterministic mint. */
    @Nullable
    public static ForgeCollectResolver collectResolver() {
        return collectResolver;
    }

    public static void setCollectResolver(@javax.annotation.Nullable ForgeCollectResolver resolver)
    {
        collectResolver = resolver;
    }

    /**
     * Seats a forge piece on any block programmatically (no ingot {@code Use} verb) — the seam a host uses to
     * turn its own workstation into a forge station. A casting pour uses this: the seated piece shows
     * {@code rawItemId}'s model above {@code blockPos}, takes {@code totalHits} hammer strikes (pinned; the
     * hammer tier can't shorten it), then delivers {@code finalItemId} (quality-stamped by a resolver) per
     * {@code deliver}. With {@code autoDeliver} the finishing strike hands it over directly (no collect step).
     *
     * <p>The AAF hammer's strike/collect verbs find this station by the aimed block's position — the block
     * needn't be an anvil (only the ingot {@code Use} verb checks for one). Returns the live slot, or
     * {@code null} if a station is already seated on that block.
     */
    @Nullable
    public static ForgeStationRegistry.Slot seat(CommandBuffer<EntityStore> commandBuffer, Vector3i blockPos, String recipe, String rawItemId,
                                                 String finalItemId, int quality, int totalHits, boolean autoDeliver, DeliverMode deliver)
    {
        Store<EntityStore> store = commandBuffer.getStore();
        ForgeStationRegistry registry = store.getResource(ForgeStationRegistry.getResourceType());
        long key = ForgeStationRegistry.key(blockPos);
        if (registry.get(key) != null) return null;

        ForgeStationRegistry.Slot slot = registry.seed(key, recipe, blockPos, 0, Math.max(1, totalHits),
                rawItemId, finalItemId, quality, true, autoDeliver, deliver);

        float yaw = ForgeVerbs.anvilYaw(store.getExternalData().getWorld(), blockPos);
        Ref<EntityStore> display = ForgeDisplay.spawn(commandBuffer, slot.ingotCentre(), ForgeRecipes.stageStack(slot), yaw);
        slot.setDisplay(display);
        return slot;
    }
}
