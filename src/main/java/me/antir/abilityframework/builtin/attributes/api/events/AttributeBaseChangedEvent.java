package me.antir.abilityframework.builtin.attributes.api.events;

import com.hypixel.hytale.component.system.CancellableEcsEvent;

import javax.annotation.Nonnull;

/**
 * Fired via {@code store.invoke(ref, event)} when an attribute's base value is about to change.
 * Cancel this event to veto the change.
 *
 * <p>The handler that processes this event recalculates the effective value after mutation
 * and clamps the current pool value if it now exceeds the new effective maximum.
 */
public class AttributeBaseChangedEvent extends CancellableEcsEvent
{
    public enum ChangeType { SET, ADJUST }

    /** Primary key — use for O(1) int dispatch. */
    public final int typeIndex;
    /** The string id of the type — for debugging. Prefer {@link #typeIndex} in dispatch. */
    @Nonnull public final String typeId;
    /** For {@link ChangeType#SET}: the new absolute base. For {@link ChangeType#ADJUST}: the delta. */
    public final double value;
    @Nonnull public final ChangeType changeType;

    private AttributeBaseChangedEvent(int typeIndex, @Nonnull String typeId, double value,
                                       @Nonnull ChangeType changeType)
    {
        this.typeIndex  = typeIndex;
        this.typeId     = typeId;
        this.value      = value;
        this.changeType = changeType;
    }

    /** Set the base to an absolute value. */
    @Nonnull
    public static AttributeBaseChangedEvent set(int typeIndex, @Nonnull String typeId, double newBase)
    {
        return new AttributeBaseChangedEvent(typeIndex, typeId, newBase, ChangeType.SET);
    }

    /** Adjust the base by a delta (positive or negative). */
    @Nonnull
    public static AttributeBaseChangedEvent adjust(int typeIndex, @Nonnull String typeId, double delta)
    {
        return new AttributeBaseChangedEvent(typeIndex, typeId, delta, ChangeType.ADJUST);
    }
}
