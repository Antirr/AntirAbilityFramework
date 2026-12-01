package me.antir.abilityframework.builtin.skillTree.data.effect;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.CombinedItemContainer;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.skillTree.data.nodes.ISkillNode;

import javax.annotation.Nullable;

/**
 * Drops an item into the buyer's inventory — a cursed tool the node's technique needs, a consumable,
 * a key item. The counterpart of the titles module's grant-item effect, on the skill-tree registry.
 *
 * <p>A levelable node grants once PER RANK, since each rank applies its own effects.
 *
 * <pre>{@code { "Type": "GrantItem", "ItemId": "Inverted_Spear_Of_Heaven", "Amount": 1 } }</pre>
 */
public class GrantItemEffect implements ISkillNodeEffect
{
    public static final BuilderCodec<GrantItemEffect> CODEC;

    private String itemId = "";
    private int amount = 1;

    public GrantItemEffect() {}

    public String getItemId() {
        return itemId;
    }

    public int getAmount() {
        return amount;
    }

    @Override
    public void apply(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, ISkillNode node)
    {
        if (itemId.isEmpty() || amount <= 0) return;

        // Through the buffer when there is one — this runs inside the unlock event's dispatch, and
        // the store-backed path would attach the Combined component while the store is processing.
        CombinedItemContainer container = commandBuffer != null
                ? InventoryComponent.getCombined(commandBuffer, ref, InventoryComponent.HOTBAR_FIRST)
                : InventoryComponent.getCombined(store, ref, InventoryComponent.HOTBAR_FIRST);
        container.addItemStack(new ItemStack(itemId, amount));
    }

    // No remove(): an item the player has been carrying, spent or dropped cannot honestly be taken
    // back when the tree is revoked.

    @Nullable
    @Override
    public String describe() {
        return itemId.isEmpty() ? null : "Grants " + amount + "x " + itemId;
    }

    static
    {
        CODEC = BuilderCodec.builder(GrantItemEffect.class, GrantItemEffect::new)
                .append(new KeyedCodec<>("ItemId", Codec.STRING), (e, v) -> e.itemId = v != null ? v : "", e -> e.itemId)
                .documentation("Item asset id to place in the buyer's inventory.").add()
                .append(new KeyedCodec<>("Amount", Codec.INTEGER), (e, v) -> e.amount = v != null ? v : 1, e -> e.amount)
                .documentation("Stack size (default 1).").add()
                .build();
    }
}
