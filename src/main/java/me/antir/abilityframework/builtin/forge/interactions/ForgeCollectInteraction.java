package me.antir.abilityframework.builtin.forge.interactions;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.SimpleInstantInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.forge.data.ForgeDisplay;
import me.antir.abilityframework.builtin.forge.data.ForgeRecipes;
import me.antir.abilityframework.builtin.forge.components.ForgeStationRegistry;
import me.antir.abilityframework.builtin.forge.data.ForgeVerbs;
import me.antir.abilityframework.builtin.forge.data.item.ForgeProgress;
import me.antir.abilityframework.builtin.itemExtension.data.ItemExtensions;
import org.joml.Vector3i;

/**
 * Hammer {@code Secondary}/{@code Use} verb: take the seated piece off the aimed anvil. If it's finished
 * the player gets the forged item; otherwise they get the ingot back with its {@link ForgeProgress} baked
 * in (even at zero strikes — pick it straight back off). Despawns the display entity and clears the station.
 */
public final class ForgeCollectInteraction extends SimpleInstantInteraction
{
    public static final BuilderCodec<ForgeCollectInteraction> CODEC = BuilderCodec.builder(
        ForgeCollectInteraction.class, ForgeCollectInteraction::new, SimpleInstantInteraction.CODEC).build();

    public ForgeCollectInteraction() {}

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
    {
        Ref<EntityStore> player = context.getEntity();
        CommandBuffer<EntityStore> cb = context.getCommandBuffer();
        if (player == null || !player.isValid() || cb == null) return;

        Store<EntityStore> store = cb.getStore();
        PlayerRef playerRef = cb.getComponent(player, PlayerRef.getComponentType());
        ForgeStationRegistry registry = store.getResource(ForgeStationRegistry.getResourceType());

        Vector3i anvil = ForgeVerbs.aimedBlock(player, cb);
        if (anvil == null) return;
        long key = ForgeStationRegistry.key(anvil);
        ForgeStationRegistry.Slot slot = registry.get(key);
        if (slot == null) return; // nothing seated here

        boolean complete = ForgeRecipes.isComplete(slot.hits(), slot.total());
        if (!complete && slot.autoDeliver())
        {
            // Auto-deliver pieces (e.g. a casting pour) can't be taken off early — they finish on the last strike.
            ForgeVerbs.send(playerRef, "Keep hammering — this piece finishes on the last strike.");
            return;
        }

        if (complete)
        {
            // A host resolver (e.g. SAO's success/fail/break odds) may take over the completed yield.
            ItemStack yield = ForgeVerbs.completedYield(store, player, playerRef, slot);
            ForgeVerbs.deliver(cb, store, player, slot, yield);
        }
        else
        {
            // Return the seated piece itself, re-stamped so re-seating continues where it left off.
            ItemStack raw = new ItemStack(ForgeRecipes.rawItem(slot), 1);
            raw = ItemExtensions.with(raw, new ForgeProgress(slot.recipe(), slot.hits(),
                slot.finalItemId(), slot.quality(), slot.fixedTotal() ? slot.total() : 0));
            raw = ItemExtensions.applyDisplay(raw);
            if (!ItemStack.isEmpty(raw))
                InventoryComponent.getCombined(store, player, InventoryComponent.HOTBAR_FIRST).addItemStack(raw);
            ForgeVerbs.send(playerRef, slot.hits() == 0
                ? "Took the piece back off the anvil."
                : "Took the unfinished piece (" + slot.hits() + "/" + slot.total() + ").");
        }

        ForgeDisplay.despawn(cb, slot.display());
        registry.remove(key);
    }
}
