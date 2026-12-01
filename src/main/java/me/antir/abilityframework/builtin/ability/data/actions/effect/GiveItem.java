package me.antir.abilityframework.builtin.ability.data.actions.effect;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.CombinedItemContainer;
import com.hypixel.hytale.server.core.inventory.transaction.ItemStackTransaction;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Note;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Puts an item in somebody's inventory.
 *
 * <pre>
 * { "GiveItem": "Cursed_Object" }
 * { "GiveItem": { "Item": "Cursed_Object", "Count": "1 + $Level" } }
 * { "GiveItem": { "Item": "Rot_Sludge", "Count": 3, "Target": "Target" } }
 * { "GiveItem": { "Item": "$Construct.Item", "Durability": 0.6,
 *                 "Metadata": { "Constructed": { "Until": { "InMinutes": 4 } } } } }
 * </pre>
 *
 * <ul>
 * <li>{@code "Item"}: a literal id (checked at compile; skipped if the item map is not loaded) or a
 *     {@code "$Note"} reference (read at runtime; unwritten or unknown gives nothing).</li>
 * <li>{@code "Count"}: a value, default 1.</li>
 * <li>{@code "Metadata"}/{@code "Durability"}: see {@link ItemStamp}.</li>
 * <li>Hotbar first, then storage. What does not fit is not dropped; {@code worked} is false only when
 *     nothing was placed.</li>
 * </ul>
 */
public final class GiveItem implements IAction
{
    private final Note item;

    /** Null for one. */
    @Nullable
    private final Value count;

    private final Subject subject;
    private final ItemStamp stamp;

    public GiveItem(Note item, @Nullable Value count, Subject subject, ItemStamp stamp)
    {
        this.item = item;
        this.count = count;
        this.subject = subject;
        this.stamp = stamp != null ? stamp : ItemStamp.NONE;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String id = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Item", "");
        if (id == null || id.isEmpty())
        {
            out.error("Item", "names the item to grant");
            return;
        }

        Note item = Note.of(id);

        // Only literals can be checked at compile; references are checked when read.
        if (!item.isReference() && !exists(id))
        {
            out.error("Item", "there is no '" + id + "' item");
            return;
        }

        out.emit(new GiveItem(item,
            Bson.has(config, "Count") ? out.value(Bson.get(config, "Count"), "GiveItem.Count", 1.0f) : null,
            Subject.of(config, "Target", out, Subject.Caster),
            ItemStamp.of(config, "GiveItem", out)));
    }

    /** Whether the asset map knows this id (true when there is no map). Shared with {@code TakeItem}. */
    static boolean exists(String itemId)
    {
        var assets = Item.getAssetMap();
        return assets == null || assets.getAsset(itemId) != null;
    }

    // ======================== RUNTIME ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null) return;

        String itemId = this.item.get(ctx);
        if (itemId.isEmpty() || !exists(itemId)) return;

        int quantity = this.count == null ? 1 : Math.round(this.count.get(ctx));
        if (quantity <= 0) return;

        CombinedItemContainer container = InventoryComponent.getCombined(
            ctx.getStore(), target, InventoryComponent.HOTBAR_FIRST);

        ItemStackTransaction placed = container.addItemStack(
            this.stamp.apply(new ItemStack(itemId, quantity), ctx));
        ItemStack left = placed.getRemainder();
        if (left != null && left.getQuantity() >= quantity) return;

        ctx.worked = true;
    }
}
