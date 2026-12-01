package me.antir.abilityframework.builtin.attributes.api;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.attributes.components.EntityAttributeMap;
import me.antir.abilityframework.builtin.attributes.data.AttributeModifier;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeValue;
import me.antir.abilityframework.builtin.attributes.data.clamp.IAttributeBound;
import me.antir.abilityframework.builtin.attributes.data.clamp.RangeBound;
import me.antir.abilityframework.builtin.attributes.data.output.AttributeOutputContext;
import me.antir.abilityframework.builtin.attributes.data.output.IAttributeOutput;
import me.antir.abilityframework.builtin.attributes.api.events.AttributeBaseChangedEvent;
import me.antir.abilityframework.builtin.attributes.api.events.AttributeChangedEvent;
import me.antir.abilityframework.builtin.attributes.api.events.AttributeModifierEvent;
import me.antir.abilityframework.builtin.attributes.systems.AttributeVetoDispatcher;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.OptionalDouble;

/**
 * Static entry point for all attribute mutations and reads.
 *
 * <p>Primary API uses {@code int typeIndex} for O(1) access. Resolve names to indices once
 * at startup using {@link EntityAttributeType#getIndex(String)} (see {@link EntityAttributeType}
 * javadoc). String convenience overloads are provided but do a map lookup on every call.
 *
 * <p>This is a thin facade over {@link EntityAttributeMap}. Each mutation follows: get map →
 * call the map method (mutation + recalc + network-queue + records a pending change) → if the
 * value changed, propagate the source type's outputs synchronously (depth 1). The
 * {@link AttributeChangedEvent} is <em>not</em> fired here — it is dispatched on the next tick by
 * {@link me.antir.attributes.systems.AttributeChangeSystem} from the recorded pending change, so
 * events fire regardless of whether the mutation went through this service or hit the component
 * directly.
 */
public final class AttributeService
{
    private AttributeService() {}

    public static void putModifier(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, int typeIndex, @Nonnull String key, @Nonnull AttributeModifier modifier)
    {
        EntityAttributeMap map = accessor.getComponent(ref, EntityAttributeMap.getComponentType());
        if (map == null) return;

        EntityAttributeType type = EntityAttributeType.get(typeIndex);
        if (type == null) return;

        if (AttributeVetoDispatcher.modifierVetoActive())
        {
            AttributeModifierEvent veto = AttributeModifierEvent.add(typeIndex, type.getId(), key, modifier);
            accessor.invoke(ref, veto);
            if (veto.isCancelled()) return;
        }
        double oldValue = modifier.getApplicationType() == AttributeModifier.ApplicationType.INSTANT
                ? map.applyInstant(typeIndex, modifier)
                : map.putModifier(typeIndex, key, modifier);
        double newValue = map.getValue(typeIndex);
        if (newValue != oldValue) propagateOutputs(ref, accessor, map, type, oldValue, newValue);
    }

    public static void applyInstant(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, int typeIndex, @Nonnull AttributeModifier modifier)
    {
        putModifier(ref, accessor, typeIndex, "", modifier);
    }

    public static void putAdditiveModifier(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, int typeIndex, @Nonnull String key, double amount)
    {
        putModifier(ref, accessor, typeIndex, key, AttributeModifier.additive(amount));
    }

    public static void putMultiplicativeModifier(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, int typeIndex, @Nonnull String key, double amount)
    {
        putModifier(ref, accessor, typeIndex, key, AttributeModifier.multiplicative(amount));
    }

    public static void putOverrideModifier(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, int typeIndex, @Nonnull String key, double amount)
    {
        putModifier(ref, accessor, typeIndex, key, AttributeModifier.override(amount));
    }

    public static void removeModifier(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, int typeIndex, @Nonnull String key)
    {
        EntityAttributeMap map = accessor.getComponent(ref, EntityAttributeMap.getComponentType());
        if (map == null) return;
        EntityAttributeType type = EntityAttributeType.get(typeIndex);
        if (type == null) return;
        if (AttributeVetoDispatcher.modifierVetoActive())
        {
            AttributeModifierEvent veto = AttributeModifierEvent.remove(typeIndex, type.getId(), key);
            accessor.invoke(ref, veto);
            if (veto.isCancelled()) return;
        }
        double oldValue = map.removeModifier(typeIndex, key);
        double newValue = map.getValue(typeIndex);
        if (newValue != oldValue) propagateOutputs(ref, accessor, map, type, oldValue, newValue);
    }

    public static void clearModifiers(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, int typeIndex)
    {
        EntityAttributeMap map = accessor.getComponent(ref, EntityAttributeMap.getComponentType());
        if (map == null) return;
        EntityAttributeType type = EntityAttributeType.get(typeIndex);
        if (type == null) return;
        double oldValue = map.clearModifiers(typeIndex);
        double newValue = map.getValue(typeIndex);
        if (newValue != oldValue) propagateOutputs(ref, accessor, map, type, oldValue, newValue);
    }

    /**
     * Clears only the modifiers declaring {@code persistence}, across every attribute, propagating
     * outputs for each attribute whose value moved.
     *
     * <p>This is the death/respawn wipe: pass {@link AttributeModifier.PersistenceType#CLEAR} to drop
     * temporary buffs while leaving {@link AttributeModifier.PersistenceType#KEEP} grants — traits,
     * titles, archetypes/grades, equipment, output-derived modifiers — untouched.
     */
    public static void clearModifiers(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull AttributeModifier.PersistenceType persistence)
    {
        EntityAttributeMap map = accessor.getComponent(ref, EntityAttributeMap.getComponentType());
        if (map == null) return;
        EntityAttributeValue[] values = map.getValues();
        for (int i = 0; i < values.length; i++)
        {
            if (values[i] == null) continue;
            EntityAttributeType type = EntityAttributeType.get(i);
            if (type == null) continue;
            double oldValue = map.clearModifiers(i, persistence);
            double newValue = map.getValue(i);
            if (newValue != oldValue) propagateOutputs(ref, accessor, map, type, oldValue, newValue);
        }
    }

    /**
     * Clears <em>every</em> modifier regardless of persistence — a full reset. For a death wipe use
     * {@link #clearModifiers(Ref, ComponentAccessor, AttributeModifier.PersistenceType)} instead, or persistent
     * grants vanish with no event to put them back.
     */
    public static void clearAllModifiers(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor)
    {
        EntityAttributeMap map = accessor.getComponent(ref, EntityAttributeMap.getComponentType());
        if (map == null) return;
        EntityAttributeValue[] values = map.getValues();
        for (int i = 0; i < values.length; i++)
        {
            if (values[i] == null) continue;
            EntityAttributeType type = EntityAttributeType.get(i);
            if (type == null) continue;
            double oldValue = map.clearModifiers(i);
            double newValue = map.getValue(i);
            if (newValue != oldValue) propagateOutputs(ref, accessor, map, type, oldValue, newValue);
        }
    }

    public static void setBase(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, int typeIndex, double newBase)
    {
        EntityAttributeMap map = accessor.getComponent(ref, EntityAttributeMap.getComponentType());
        if (map == null) return;
        EntityAttributeType type = EntityAttributeType.get(typeIndex);
        if (type == null) return;
        if (AttributeVetoDispatcher.baseVetoActive())
        {
            AttributeBaseChangedEvent veto = AttributeBaseChangedEvent.set(typeIndex, type.getId(), newBase);
            accessor.invoke(ref, veto);
            if (veto.isCancelled()) return;
        }
        double oldValue = map.setBase(typeIndex, newBase);
        double newValue = map.getValue(typeIndex);
        if (newValue != oldValue) propagateOutputs(ref, accessor, map, type, oldValue, newValue);
    }

    public static void adjustBase(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, int typeIndex, double delta)
    {
        EntityAttributeMap map = accessor.getComponent(ref, EntityAttributeMap.getComponentType());
        if (map == null) return;
        EntityAttributeType type = EntityAttributeType.get(typeIndex);
        if (type == null) return;
        if (AttributeVetoDispatcher.baseVetoActive())
        {
            AttributeBaseChangedEvent veto = AttributeBaseChangedEvent.adjust(typeIndex, type.getId(), delta);
            accessor.invoke(ref, veto);
            if (veto.isCancelled()) return;
        }
        double oldValue = map.adjustBase(typeIndex, delta);
        double newValue = map.getValue(typeIndex);
        if (newValue != oldValue) propagateOutputs(ref, accessor, map, type, oldValue, newValue);
    }

    // setCurrent/adjustCurrent have no outputs to propagate (they mutate the pool directly, not
    // the formula). The component records the pending change, so AttributeChangeSystem fires the
    // event next tick — nothing to do here beyond the mutation.
    public static void setCurrent(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, int typeIndex, double value)
    {
        EntityAttributeMap map = accessor.getComponent(ref, EntityAttributeMap.getComponentType());
        if (map == null) return;
        map.setCurrent(typeIndex, value);
    }

    public static void adjustCurrent(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, int typeIndex, double delta)
    {
        EntityAttributeMap map = accessor.getComponent(ref, EntityAttributeMap.getComponentType());
        if (map == null) return;
        map.setCurrent(typeIndex, map.getValue(typeIndex) + delta);
    }

    public static double getValue(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, int typeIndex)
    {
        EntityAttributeMap map = accessor.getComponent(ref, EntityAttributeMap.getComponentType());
        return map != null ? map.getValue(typeIndex) : 0.0;
    }

    public static double getBase(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, int typeIndex)
    {
        EntityAttributeMap map = accessor.getComponent(ref, EntityAttributeMap.getComponentType());
        return map != null ? map.getBase(typeIndex) : 0.0;
    }

    /**
     * This attribute's value as a fraction of its {@link RangeBound}
     * capacity ({@code (value - min) / (max - min)}), or {@link OptionalDouble#empty()} if the attribute
     * has no range bound. Exceeds {@code 1.0} while an "overcharge" VALUE-override modifier is active.
     */
    @Nonnull
    public static OptionalDouble asPercent(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, int typeIndex)
    {
        EntityAttributeMap map = accessor.getComponent(ref, EntityAttributeMap.getComponentType());
        if (map == null) return OptionalDouble.empty();
        EntityAttributeValue attr = map.get(typeIndex);
        return attr != null ? attr.asPercent() : OptionalDouble.empty();
    }

    /**
     * True when an "overcharge" VALUE-override modifier is holding this attribute above its max. Adjust
     * actions gate on this — the ±step nudges are refused while it is {@code true}.
     */
    public static boolean hasValueOverride(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, int typeIndex)
    {
        EntityAttributeMap map = accessor.getComponent(ref, EntityAttributeMap.getComponentType());
        if (map == null) return false;
        EntityAttributeValue attr = map.get(typeIndex);
        return attr != null && attr.hasValueOverride();
    }

    @Nullable
    public static EntityAttributeType getType(int typeIndex) {
        return EntityAttributeType.get(typeIndex);
    }

    /** Returns the bound for this entity's attribute, or {@code null} if no bounding is active. */
    @Nullable
    public static IAttributeBound getBound(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, int typeIndex)
    {
        EntityAttributeMap map = accessor.getComponent(ref, EntityAttributeMap.getComponentType());
        return map != null ? map.getBound(typeIndex) : null;
    }

    /**
     * Returns the bound cast to {@code type}, or {@code null} if absent or a different
     * implementation.
     */
    @Nullable
    public static <T extends IAttributeBound> T getBound(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, int typeIndex, @Nullable Class<T> type)
    {
        EntityAttributeMap map = accessor.getComponent(ref, EntityAttributeMap.getComponentType());
        return map != null ? map.getBound(typeIndex, type) : null;
    }

    /**
     * Sets the bound for this entity's attribute, recalculates, and fires events if the value
     * changed. Pass {@code null} to remove bounding entirely.
     * To update an existing bound: get it via {@link #getBound}, create a modified version,
     * then call this method with the new instance.
     */
    public static void setBound(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, int typeIndex, @Nullable IAttributeBound bound)
    {
        EntityAttributeMap map = accessor.getComponent(ref, EntityAttributeMap.getComponentType());
        if (map == null) return;
        EntityAttributeType type = EntityAttributeType.get(typeIndex);
        if (type == null) return;
        double oldValue = map.setBound(typeIndex, bound);
        double newValue = map.getValue(typeIndex);
        if (newValue != oldValue) propagateOutputs(ref, accessor, map, type, oldValue, newValue);
    }

    /** Removes the bound for this entity's attribute, setting it to unclamped. */
    public static void clearBound(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, int typeIndex)
    {
        setBound(ref, accessor, typeIndex, null);
    }

    // ── String convenience overloads (index lookup on every call) ─────────────
    public static void putModifier(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull String typeId,
                                   @Nonnull String key, @Nonnull AttributeModifier modifier)
    {
        putModifier(ref, accessor, EntityAttributeType.getIndex(typeId), key, modifier);
    }

    public static void applyInstant(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull String typeId, @Nonnull AttributeModifier modifier)
    {
        applyInstant(ref, accessor, EntityAttributeType.getIndex(typeId), modifier);
    }

    public static void removeModifier(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull String typeId, @Nonnull String key)
    {
        removeModifier(ref, accessor, EntityAttributeType.getIndex(typeId), key);
    }

    public static void clearModifiers(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull String typeId)
    {
        clearModifiers(ref, accessor, EntityAttributeType.getIndex(typeId));
    }

    public static void setBase(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull String typeId, double value)
    {
        setBase(ref, accessor, EntityAttributeType.getIndex(typeId), value);
    }

    public static void adjustBase(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull String typeId, double delta)
    {
        adjustBase(ref, accessor, EntityAttributeType.getIndex(typeId), delta);
    }

    public static void setCurrent(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull String typeId, double value)
    {
        setCurrent(ref, accessor, EntityAttributeType.getIndex(typeId), value);
    }

    public static void adjustCurrent(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull String typeId, double delta)
    {
        adjustCurrent(ref, accessor, EntityAttributeType.getIndex(typeId), delta);
    }

    public static double getValue(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull String typeId)
    {
        return getValue(ref, accessor, EntityAttributeType.getIndex(typeId));
    }

    public static double getBase(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull String typeId)
    {
        return getBase(ref, accessor, EntityAttributeType.getIndex(typeId));
    }

    @Nonnull
    public static OptionalDouble asPercent(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull String typeId)
    {
        return asPercent(ref, accessor, EntityAttributeType.getIndex(typeId));
    }

    public static boolean hasValueOverride(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull String typeId)
    {
        return hasValueOverride(ref, accessor, EntityAttributeType.getIndex(typeId));
    }

    @Nullable
    public static IAttributeBound getBound(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull String typeId)
    {
        return getBound(ref, accessor, EntityAttributeType.getIndex(typeId));
    }

    @Nullable
    public static <T extends IAttributeBound> T getBound(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull String typeId, @Nullable Class<T> type)
    {
        return getBound(ref, accessor, EntityAttributeType.getIndex(typeId), type);
    }

    public static void setBound(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull String typeId, @Nullable IAttributeBound bound)
    {
        setBound(ref, accessor, EntityAttributeType.getIndex(typeId), bound);
    }

    public static void clearBound(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull String typeId)
    {
        clearBound(ref, accessor, EntityAttributeType.getIndex(typeId));
    }

    /**
     * Re-applies EVERY attribute type's outputs from the entity's CURRENT values. Outputs normally
     * fire only when the source value CHANGES — but the modifiers they install are session state,
     * so after a load/join/respawn a derived attribute (Toughness → Damage) sits at its base until
     * the source moves again. Call this whenever the map's derived state may have been dropped
     * while the sources kept their values (join does this automatically; content respawn paths
     * should too). Idempotent: outputs replace by key.
     */
    public static void reseedOutputs(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor)
    {
        EntityAttributeMap map = accessor.getComponent(ref, EntityAttributeMap.getComponentType());
        if (map == null) return;
        int count = map.getValues().length;
        for (int i = 0; i < count; i++)
        {
            EntityAttributeType type = EntityAttributeType.get(i);
            if (type == null || type.getOutputs().length == 0) continue;
            double value = map.getValue(i);
            propagateOutputs(ref, accessor, map, type, value, value);
        }
    }

    /** Internal */
    /**
     * Runs the source type's outputs synchronously (depth 1) so derived attributes settle within
     * the same call. The {@link AttributeChangedEvent} itself is <em>not</em> fired here — the
     * component already recorded a pending change, and {@link me.antir.attributes.systems.AttributeChangeSystem}
     * dispatches the event on the next tick.
     */
    private static void propagateOutputs(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull EntityAttributeMap map,
                                         @Nonnull EntityAttributeType type, double oldValue, double newValue)
    {
        IAttributeOutput[] outputs = type.getOutputs();
        for (int i = 0; i < outputs.length; i++)
        {
            outputs[i].apply(new AttributeOutputContext(ref, accessor, map, type, i, oldValue, newValue));
        }
    }
}
