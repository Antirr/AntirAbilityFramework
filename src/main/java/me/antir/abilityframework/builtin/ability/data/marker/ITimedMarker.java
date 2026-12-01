package me.antir.abilityframework.builtin.ability.data.marker;

import me.antir.abilityframework.builtin.ability.components.markers.IMarker;

/**
 * A marker whose duration the {@code AddComponent} site decides, where the value layer is in scope
 * (the decoded {@code Body} is a shared prototype):
 *
 * <pre>
 * { "AddComponent": { "Type": "Parry", "Seconds": "max(0.06, 0.3 * Cooldown.Charges / 4)",
 *                     "Body": { "Angle": 70 } } }
 * </pre>
 *
 * Called before attach, so {@link IMarker#onAttached} can stamp the absolute deadline.
 */
public interface ITimedMarker
{
    /** Seconds from landing; zero or less means no clock. Markers without an indefinite form clamp. */
    void setSeconds(float seconds);
}
