package me.antir.abilityframework.builtin.ability.data.actions.effect;

import com.hypixel.hytale.component.Ref;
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
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Takes an item out of somebody's inventory.
 *
 * <pre>
 * { "TakeItem": "Cursed_Object" }
 * { "TakeItem": { "Item": "Talisman", "Count": 2 } }
 * { "TakeItem": { "Item": "Rot_Sludge", "Count": 99, "Partial": true, "Target": "Target" } }
 * </pre>
 *
 * <ul>
 * <li>A verb, not a {@code Resources} cost, so consumption can depend on what the cast found. Pair
 *     with a {@code Require} on the item for "must have, spent on success".</li>
 * <li>All or nothing unless {@code "Partial": true}, which makes {@code Count} a ceiling.</li>
 * <li>{@code worked} is true when anything was removed.</li>
 * </ul>
 */
public final class TakeItem implements IAction
{
    private final String itemId;

    /** Null for one. */
    @Nullable
    private final Value count;

    private final boolean partial;

    private final Subject subject;

    public TakeItem(String itemId, @Nullable Value count, boolean partial, Subject subject)
    {
        this.itemId = itemId;
        this.count = count;
        this.partial = partial;
        this.subject = subject;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String id = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Item", "");
        if (id == null || id.isEmpty())
        {
            out.error("Item", "names the item to take");
            return;
        }

        if (!GiveItem.exists(id))
        {
            out.error("Item", "there is no '" + id + "' item");
            return;
        }

        out.emit(new TakeItem(id,
            Bson.has(config, "Count") ? out.value(Bson.get(config, "Count"), "TakeItem.Count", 1.0f) : null,
            Bson.bool(config, "Partial", false),
            Subject.of(config, "Target", out, Subject.Caster)));
    }

    // ======================== RUNTIME ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null) return;

        int quantity = this.count == null ? 1 : Math.round(this.count.get(ctx));
        if (quantity <= 0) return;

        CombinedItemContainer container = InventoryComponent.getCombined(
            ctx.getStore(), target, InventoryComponent.HOTBAR_FIRST);

        ItemStackTransaction taken = container.removeItemStack(
            new ItemStack(this.itemId, quantity), !this.partial, true);
        if (!taken.succeeded()) return;

        ctx.worked = true;
    }
}
