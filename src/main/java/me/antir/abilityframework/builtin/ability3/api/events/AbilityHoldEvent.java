package me.antir.abilityframework.builtin.ability3.api.events;

import com.hypixel.hytale.component.system.EcsEvent;

/** Press/release of a held ability input (CastAbility interaction, Mode: Held). */
public class AbilityHoldEvent extends EcsEvent
{
    private final String abilityId;
    private final boolean pressed;
    /** Seconds held; only meaningful on release. */
    private final float heldSeconds;
    /** Item-bound hold: skip the learned/unlock gate (see AbilityActivator#activate). */
    private final boolean forced;

    public AbilityHoldEvent(String abilityId, boolean pressed, float heldSeconds)
    {
        this(abilityId, pressed, heldSeconds, false);
    }

    public AbilityHoldEvent(String abilityId, boolean pressed, float heldSeconds, boolean forced)
    {
        this.abilityId = abilityId;
        this.pressed = pressed;
        this.heldSeconds = Math.max(0.0f, heldSeconds);
        this.forced = forced;
    }

    public String abilityId() {
        return abilityId;
    }

    public boolean pressed() {
        return pressed;
    }

    public float heldSeconds() {
        return heldSeconds;
    }

    public boolean forced() {
        return forced;
    }
}
