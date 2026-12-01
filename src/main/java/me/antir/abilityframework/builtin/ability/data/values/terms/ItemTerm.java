package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.CombinedItemContainer;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;

import javax.annotation.Nullable;

/**
 * How many of an item the subject is carrying: the reading half of {@code TakeItem}, for a
 * {@code Require} guarding a reagent that is taken only on success.
 *
 * <pre>
 * "Item.Talisman"            count in the bag
 * "Item.Held.Talisman"       count in the stack in hand
 * </pre>
 *
 * <ul>
 * <li>Subject: the victim in scope when there is one, else the caster.</li>
 * <li>Counts the {@code HOTBAR_FIRST} combined container, the same one {@code TakeItem} and
 *     {@code GiveItem} use, so a guard agrees with the take it guards.</li>
 * <li>{@link Stage#TICK}: the cast itself may change the bag.</li>
 * <li>The id is not checked at compile; a misspelling reads 0, same as "has none".</li>
 * </ul>
 */
public final class ItemTerm implements Term
{
    private static final int CARRIED = 0;

    private static final int HELD = 1;

    public static final Term.Binder BINDER = ItemTerm::bind;

    private final int where;
    private final String itemId;

    private ItemTerm(int where, String itemId)
    {
        this.where = where;
        this.itemId = itemId;
    }

    /** The id is everything after an optional {@code Held.}: item ids may contain dots. */
    @Nullable
    private static Term bind(String args)
    {
        if (args == null || args.isEmpty()) return null;

        if (args.startsWith("Held."))
        {
            String id = args.substring("Held.".length());
            return id.isEmpty() ? null : new ItemTerm(HELD, id);
        }
        return new ItemTerm(CARRIED, args);
    }

    @Override
    public Stage getStage() {
        return Stage.TICK;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        Ref<EntityStore> subject = Term.subject(context, true, entityRef);
        ComponentAccessor<EntityStore> accessor = context.getStore();
        if (subject == null || !subject.isValid() || accessor == null) return 0.0f;

        if (this.where == HELD)
        {
            InventoryComponent.Hotbar hotbar = accessor.getComponent(subject, InventoryComponent.Hotbar.getComponentType());
            ItemStack held = hotbar != null ? hotbar.getActiveItem() : null;
            return held != null && !ItemStack.isEmpty(held) && this.itemId.equals(held.getItemId())
                ? held.getQuantity() : 0.0f;
        }

        CombinedItemContainer bag = InventoryComponent.getCombined(accessor, subject, InventoryComponent.HOTBAR_FIRST);
        if (bag == null) return 0.0f;
        return bag.countItemStacks(stack -> this.itemId.equals(stack.getItemId()));
    }
}
