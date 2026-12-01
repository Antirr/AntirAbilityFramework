package me.antir.abilityframework.builtin.ability3.integration.forge;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityLevelUpEvent;
import me.antir.abilityframework.builtin.forge.data.ForgeRecipes;
import me.antir.abilityframework.builtin.forge.data.item.HammerData;
import me.antir.abilityframework.builtin.itemExtension.data.ItemExtensions;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * The ability→forge integration bridge (the forge itself never imports the ability layer): when a player
 * levels the Blacksmithing ability, re-stamp every hammer in their inventory so it forges in fewer strikes
 * ({@link ForgeRecipes#hitsForLevel}). The buff lives on the item stack (visible in its tooltip) and is
 * reset if the hammer is dropped (the forge's own HammerDropResetSystem).
 */
public final class HammerBuffSystem extends EntityEventSystem<EntityStore, AbilityLevelUpEvent>
{
    /** The passive progression ability whose level-ups buff hammers (SAO's Blacksmithing proficiency). */
    public static final String BLACKSMITHING_ABILITY = "Blacksmithing";

    public HammerBuffSystem()
    {
        super(AbilityLevelUpEvent.class);
    }

    @Override
    public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull AbilityLevelUpEvent event)
    {
        if (!BLACKSMITHING_ABILITY.equals(event.abilityId)) return;

        Ref<EntityStore> player = chunk.getReferenceTo(index);
        int buffed = ForgeRecipes.hitsForLevel(event.newLevel);

        ItemContainer inventory = InventoryComponent.getCombined(store, player, InventoryComponent.EVERYTHING);
        for (short slot = 0; slot < inventory.getCapacity(); slot++)
        {
            ItemStack stack = inventory.getItemStack(slot);
            if (ItemStack.isEmpty(stack)) continue;
            if (ItemExtensions.get(stack, HammerData.KEYED_CODEC) == null) continue; // not a hammer

            ItemStack updated = ItemExtensions.with(stack, new HammerData(buffed));
            updated = ItemExtensions.applyDisplay(updated);
            inventory.setItemStackForSlot(slot, updated, false);
        }

        PlayerRef playerRef = store.getComponent(player, PlayerRef.getComponentType());
        if (playerRef != null)
            playerRef.sendMessage(com.hypixel.hytale.server.core.Message.raw(
                "Blacksmithing Lv" + event.newLevel + " — your hammers now forge in " + buffed + " strikes."));
    }

    @Nullable
    @Override
    public Query<EntityStore> getQuery()
    {
        return PlayerRef.getComponentType();
    }
}
