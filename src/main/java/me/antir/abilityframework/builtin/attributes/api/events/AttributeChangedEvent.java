package me.antir.abilityframework.builtin.attributes.api.events;

import com.hypixel.hytale.component.system.CancellableEcsEvent;
import me.antir.abilityframework.builtin.attributes.systems.AttributeChangedDispatcher;

import javax.annotation.Nullable;

/**
 * Fired after an attribute's effective value changes.
 *
 * <p>{@link #typeIndex} is the primary key — use it for O(1) int dispatch in
 * {@link AttributeChangedDispatcher}. {@link #typeId} is
 * included for debugging and logging only.
 */
public class AttributeChangedEvent extends CancellableEcsEvent
{
    public final  int    typeIndex;
    /** The string id of the type — for debugging. Prefer {@link #typeIndex} in dispatch. */
    @Nullable public final String typeId;
    public final double oldValue;
    public final double newValue;

    public AttributeChangedEvent(int typeIndex, @Nullable String typeId, double oldValue, double newValue)
    {
        this.typeIndex = typeIndex;
        this.typeId    = typeId;
        this.oldValue  = oldValue;
        this.newValue  = newValue;
    }

    public double getDelta() { return newValue - oldValue; }
}
