package me.antir.abilityframework.builtin.forge.interactions;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.SimpleInstantInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.forge.components.ForgeStationRegistry;
import me.antir.abilityframework.builtin.forge.data.ForgeDisplay;
import me.antir.abilityframework.builtin.forge.data.ForgeRecipes;
import me.antir.abilityframework.builtin.forge.data.ForgeVerbs;
import me.antir.abilityframework.builtin.forge.data.*;
import me.antir.abilityframework.builtin.forge.data.item.HammerData;
import me.antir.abilityframework.builtin.forge.events.ForgeCompleteEvent;
import me.antir.abilityframework.builtin.forge.events.ForgeStrikeEvent;
import me.antir.abilityframework.builtin.itemExtension.data.ItemExtensions;
import org.joml.Vector3i;

import javax.annotation.Nonnull;

/**
 * The "connect" verb, reached as the {@code Next} step of the hammer's native swing chain so it fires at
 * the swing's contact frame (the swing animation + swing sound come from the preceding {@code Simple}
 * step's {@code Effects}; the {@code RunTime}s sequence the whole thing so anim/sound/impact stay in sync).
 * It re-raycasts the anvil the player is aiming at, advances that station one strike, plays the clang +
 * spark on the seated piece, swaps the model to the finished item when done, and fires
 * {@link ForgeStrikeEvent} / {@link ForgeCompleteEvent} on the striking player (the progression seam).
 */
public final class ForgeStrikeInteraction extends SimpleInstantInteraction
{
    public static final BuilderCodec<ForgeStrikeInteraction> CODEC = BuilderCodec.builder(
        ForgeStrikeInteraction.class, ForgeStrikeInteraction::new, SimpleInstantInteraction.CODEC).build();

    public ForgeStrikeInteraction() {}

    @Override
    protected void firstRun(@Nonnull InteractionType type, InteractionContext context, @Nonnull CooldownHandler cooldownHandler)
    {
        Ref<EntityStore> player = context.getEntity();
        CommandBuffer<EntityStore> cb = context.getCommandBuffer();
        if (player == null || !player.isValid() || cb == null) return;

        Store<EntityStore> store = cb.getStore();
        PlayerRef playerRef = cb.getComponent(player, PlayerRef.getComponentType());
        ForgeStationRegistry registry = store.getResource(ForgeStationRegistry.getResourceType());

        Vector3i anvil = ForgeVerbs.aimedBlock(player, cb);
        if (anvil == null) return; // whiffed — the player looked away before the hammer connected
        ForgeStationRegistry.Slot slot = registry.get(ForgeStationRegistry.key(anvil));
        if (slot == null) return;  // not aiming at a seated piece
        if (ForgeRecipes.isComplete(slot.hits(), slot.total()))
        {
            ForgeVerbs.send(playerRef, "It's forged — right-click / F to collect it.");
            return;
        }

        // The hammer in hand sets how many strikes this piece takes (per HammerData tier) — UNLESS the
        // seated piece pinned its own hit count (a host recipe), in which case the hammer doesn't override it.
        if (!slot.fixedTotal())
        {
            ForgeVerbs.Held held = ForgeVerbs.held(cb, player);
            HammerData hammerData = held == null || ItemStack.isEmpty(held.stack()) ? null : ItemExtensions.get(held.stack(), HammerData.KEYED_CODEC);
            slot.setTotal(hammerData != null ? Math.max(ForgeRecipes.MIN_HITS, hammerData.getHitsToFinish()) : ForgeRecipes.DEFAULT_HITS);
        }

        slot.addHit();
        ForgeVerbs.clang(store, slot.ingotCentre());

        boolean complete = ForgeRecipes.isComplete(slot.hits(), slot.total());
        cb.invoke(player, new ForgeStrikeEvent(slot.recipe(), new Vector3i(slot.anvilPos()),
            slot.rawItemId(), slot.finalItemId(), slot.hits(), slot.total(), slot.quality()));
        if (!complete) return;

        cb.invoke(player, new ForgeCompleteEvent(slot.recipe(), new Vector3i(slot.anvilPos()),
            slot.rawItemId(), slot.finalItemId(), slot.total(), slot.quality()));
        if (slot.autoDeliver())
        {
            // No collect step — the finishing strike itself hands the piece over (casting-style).
            ItemStack yield = ForgeVerbs.completedYield(store, player, playerRef, slot);
            ForgeVerbs.deliver(cb, store, player, slot, yield);
            ForgeDisplay.despawn(cb, slot.display());
            registry.remove(ForgeStationRegistry.key(slot.anvilPos()));
        }
        else
        {
            float anvilYaw = ForgeVerbs.anvilYaw(store.getExternalData().getWorld(), slot.anvilPos());
            ForgeDisplay.swap(cb, slot.display(), slot.ingotCentre(), ForgeRecipes.stageStack(slot), anvilYaw);
            ForgeVerbs.send(playerRef, "The piece is forged — right-click / F to collect it.");
        }
    }
}
