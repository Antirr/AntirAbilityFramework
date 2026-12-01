package me.antir.abilityframework.builtin.forge.commands;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.forge.data.ForgeRecipes;

/**
 * {@code /aaf forge} — hands over the prototype forging kit: an anvil, a hammer, and a raw ingot.
 * Place the anvil, Use (F) the ingot on it to seat the ingot, hold attack with the hammer to forge,
 * then Use (F) the hammer on the finished piece to collect it.
 */
public final class ForgeCommand extends AbstractPlayerCommand
{
    public ForgeCommand()
    {
        super("forge", "Give the interactive-forging prototype kit (anvil, hammer, ingot)");
    }

    @Override
    protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
    {
        var inventory = InventoryComponent.getCombined(store, ref, InventoryComponent.HOTBAR_FIRST);
        inventory.addItemStack(new ItemStack(ForgeRecipes.ANVIL_BLOCK_ID, 1));
        inventory.addItemStack(new ItemStack(ForgeRecipes.HAMMER_ID, 1));
        inventory.addItemStack(new ItemStack(ForgeRecipes.HAMMER_STEEL_ID, 1));
        inventory.addItemStack(new ItemStack(ForgeRecipes.INGOT_ITEM_ID, 4));
        context.sendMessage(Message.raw("Forging kit: place the anvil, Use (F) an ingot on it, left-click the hammer to forge (one strike per click), then right-click / F to collect. Steel hammer forges in fewer strikes; a dropped hammer loses its buff."));
    }
}
