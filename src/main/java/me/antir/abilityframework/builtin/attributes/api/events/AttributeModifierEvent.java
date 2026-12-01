package me.antir.abilityframework.builtin.attributes.api.events;

import com.hypixel.hytale.component.system.CancellableEcsEvent;
import me.antir.abilityframework.builtin.attributes.data.AttributeModifier;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Fired via {@code store.invoke(ref, event)} when a modifier is about to be added to or
 * removed from an attribute. Cancel this event to block the change.
 *
 * <p>Use the static factory methods rather than the constructor directly.
 */
public class AttributeModifierEvent extends CancellableEcsEvent
{
    public enum ModifyType { ADD, REMOVE }

    /** Primary key — use for O(1) int dispatch. */
    public final int typeIndex;
    /** The string id of the type — for debugging. Prefer {@link #typeIndex} in dispatch. */
    @Nonnull  public final String typeId;
    @Nonnull  public final String key;
    /** The modifier to add. {@code null} for {@link ModifyType#REMOVE}. */
    @Nullable public final AttributeModifier modifier;
    @Nonnull  public final ModifyType modifyType;

    private AttributeModifierEvent(int typeIndex, @Nonnull String typeId, @Nonnull String key, @Nullable AttributeModifier modifier, @Nonnull ModifyType modifyType)
    {
        this.typeIndex  = typeIndex;
        this.typeId     = typeId;
        this.key        = key;
        this.modifier   = modifier;
        this.modifyType = modifyType;
    }

    @Nonnull
    public static AttributeModifierEvent add(int typeIndex, @Nonnull String typeId, @Nonnull String key, @Nonnull AttributeModifier modifier)
    {
        return new AttributeModifierEvent(typeIndex, typeId, key, modifier, ModifyType.ADD);
    }

    @Nonnull
    public static AttributeModifierEvent addAdditive(int typeIndex, @Nonnull String typeId, @Nonnull String key, double amount)
    {
        return add(typeIndex, typeId, key, AttributeModifier.additive(amount));
    }

    @Nonnull
    public static AttributeModifierEvent addMultiplicative(int typeIndex, @Nonnull String typeId, @Nonnull String key, double amount)
    {
        return add(typeIndex, typeId, key, AttributeModifier.multiplicative(amount));
    }

    @Nonnull
    public static AttributeModifierEvent addOverride(int typeIndex, @Nonnull String typeId, @Nonnull String key, double amount)
    {
        return add(typeIndex, typeId, key, AttributeModifier.override(amount));
    }

    @Nonnull
    public static AttributeModifierEvent remove(int typeIndex, @Nonnull String typeId, @Nonnull String key)
    {
        return new AttributeModifierEvent(typeIndex, typeId, key, null, ModifyType.REMOVE);
    }
}
