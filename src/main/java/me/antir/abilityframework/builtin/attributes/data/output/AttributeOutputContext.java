package me.antir.abilityframework.builtin.attributes.data.output;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.attributes.components.EntityAttributeMap;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;

import javax.annotation.Nonnull;

/**
 * Context passed to {@link IAttributeOutput#apply} and {@link IAttributeOutput#remove}
 * when an attribute's effective value changes.
 */
public class AttributeOutputContext
{
    @Nonnull public final Ref<EntityStore>     ref;
    @Nonnull public final ComponentAccessor<EntityStore> store;
    @Nonnull public final EntityAttributeMap   map;
    @Nonnull public final EntityAttributeType  sourceType;
    /** Zero-based index of this output within {@code sourceType.getOutputs()}, used for key generation. */
    public final int    outputIndex;
    public final double oldValue;
    public final double newValue;

    public AttributeOutputContext(@Nonnull Ref<EntityStore> ref, @Nonnull ComponentAccessor<EntityStore> store, @Nonnull EntityAttributeMap map,
                                  @Nonnull EntityAttributeType sourceType, int outputIndex, double oldValue, double newValue)
    {
        this.ref = ref;
        this.store = store;
        this.map = map;
        this.sourceType = sourceType;
        this.outputIndex = outputIndex;
        this.oldValue = oldValue;
        this.newValue = newValue;
    }

    /** Canonical modifier key used by outputs so apply/remove always target the same modifier. */
    @Nonnull
    public String outputKey() {
        return "attr:" + sourceType.getId() + ":out:" + outputIndex;
    }
}
