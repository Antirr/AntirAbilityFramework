package me.antir.abilityframework.builtin.attributes.network;

import me.antir.abilityframework.builtin.attributes.data.AttributeModifier;
import me.antir.abilityframework.builtin.attributes.components.EntityAttributeMap;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;

/**
 * One trackable change to an attribute, keyed by integer type index for zero-allocation
 * lookup. Queued in {@link EntityAttributeMap} for network sync.
 */
public class AttributeNetworkUpdate
{
    public enum Op { INIT, SET_CURRENT, BASE_SET, BASE_ADJUST, PUT_MODIFIER, REMOVE_MODIFIER }

    public final int typeIndex;
    @Nonnull public final Op  op;
    /** Current value / base value / delta. Mutable for coalescing. */
    public double  value;
    @Nullable public final String modifierKey;
    @Nullable public final AttributeModifier modifier;
    @Nullable public final Map<String, AttributeModifier> allModifiers;

    private AttributeNetworkUpdate(int typeIndex, @Nonnull Op op, double value, @Nullable String modifierKey,
                                    @Nullable AttributeModifier modifier, @Nullable Map<String, AttributeModifier> allModifiers)
    {
        this.typeIndex = typeIndex;
        this.op = op;
        this.value = value;
        this.modifierKey = modifierKey;
        this.modifier = modifier;
        this.allModifiers = allModifiers;
    }

    @Nonnull
    public static AttributeNetworkUpdate init(int typeIndex, double currentValue, @Nonnull Map<String, AttributeModifier> modifiers)
    {
        return new AttributeNetworkUpdate(typeIndex, Op.INIT, currentValue, null, null, modifiers);
    }

    @Nonnull
    public static AttributeNetworkUpdate setCurrent(int typeIndex, double value)
    {
        return new AttributeNetworkUpdate(typeIndex, Op.SET_CURRENT, value, null, null, null);
    }

    @Nonnull
    public static AttributeNetworkUpdate baseSet(int typeIndex, double value)
    {
        return new AttributeNetworkUpdate(typeIndex, Op.BASE_SET, value, null, null, null);
    }

    @Nonnull
    public static AttributeNetworkUpdate baseAdjust(int typeIndex, double delta)
    {
        return new AttributeNetworkUpdate(typeIndex, Op.BASE_ADJUST, delta, null, null, null);
    }

    @Nonnull
    public static AttributeNetworkUpdate putModifier(int typeIndex, @Nonnull String key, @Nonnull AttributeModifier modifier)
    {
        return new AttributeNetworkUpdate(typeIndex, Op.PUT_MODIFIER, 0.0, key, modifier, null);
    }

    @Nonnull
    public static AttributeNetworkUpdate removeModifier(int typeIndex, @Nonnull String key)
    {
        return new AttributeNetworkUpdate(typeIndex, Op.REMOVE_MODIFIER, 0.0, key, null, null);
    }
}
