package me.antir.abilityframework.builtin.forge.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.event.events.ecs.DropItemEvent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.forge.data.item.HammerData;
import me.antir.abilityframework.builtin.itemExtension.data.ItemExtensions;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Resets a hammer's {@link HammerData} to its authored default the moment it's dropped from inventory, so a
 * personal Blacksmithing buff (applied by the ability-side HammerBuffSystem bridge) doesn't travel with a dropped/traded
 * hammer. Fires on {@link DropItemEvent.Drop} (invoked on the dropping player, BEFORE the item entity spawns);
 * stripping the per-stack override lets the item-config default re-resolve.
 */
public final class HammerDropResetSystem extends EntityEventSystem<EntityStore, DropItemEvent.Drop>
{
    public HammerDropResetSystem()
    {
        super(DropItemEvent.Drop.class);
    }

    @Override
    public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull DropItemEvent.Drop event)
    {
        ItemStack stack = event.getItemStack();
        if (ItemStack.isEmpty(stack)) return;
        if (ItemExtensions.get(stack, HammerData.KEYED_CODEC) == null) return; // not a hammer

        // Strip the per-stack override → the authored default re-resolves.
        ItemStack reset = ItemExtensions.with(stack, HammerData.KEYED_CODEC, null);
        reset = ItemExtensions.applyDisplay(reset);
        event.setItemStack(reset);
    }

    @Nullable
    @Override
    public Query<EntityStore> getQuery()
    {
        return PlayerRef.getComponentType();
    }
}
