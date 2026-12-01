package me.antir.abilityframework.builtin.ability7.core.status.combat;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.core.status.Held;

/**
 * Worn by an attacker whose swing a defence does not fully answer. Read off the attacker by
 * {@link Defend}; does nothing on its own.
 *
 * <pre>
 * { "Perilous": {} }                                           // neither parryable nor guardable
 * { "Perilous": { "Parryable": true } }                         // a heavy: deflect it, do not block it
 * { "Perilous": { "Guardable": true, "Pierce": 0.6 } }          // 60% goes through the wall
 * { "Perilous": { "Guardable": true, "Breaks": true } }         // blocking it breaks you
 * </pre>
 *
 * <p>Worn for the swing: raised in a cast it lasts while the cast runs, or for {@code Seconds}. Four
 * dials, not a kind enum; the bare form is the strongest.
 */
public final class Perilous extends Held
{
    boolean parryable;
    boolean guardable;
    /** For a guardable blow, the share in {@code [0, 1]} that goes past the stance. */
    float pierce;
    /** Guarding it strips the guard outright. */
    boolean breaks;

    public static Perilous worn(boolean parryable, boolean guardable, float pierce, boolean breaks)
    {
        Perilous p = new Perilous();
        p.parryable = parryable;
        p.guardable = guardable;
        p.pierce = Math.clamp(pierce, 0f, 1f);
        p.breaks = breaks;
        return p;
    }

    public boolean parryable() {
        return parryable;
    }

    public boolean guardable() {
        return guardable;
    }

    public float pierce() {
        return pierce;
    }

    public boolean breaks() {
        return breaks;
    }

    @Override
    public Component<EntityStore> clone() {
        return copyHeld(worn(parryable, guardable, pierce, breaks));
    }

    @Override
    public String toString()
    {
        return "Perilous{" + (parryable ? "parryable " : "") + (guardable ? "guardable " : "")
            + (pierce > 0f ? "pierce=" + pierce + " " : "") + (breaks ? "breaks" : "") + "}";
    }
}
