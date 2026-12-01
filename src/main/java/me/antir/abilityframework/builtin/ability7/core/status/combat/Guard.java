package me.antir.abilityframework.builtin.ability7.core.status.combat;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.core.status.Held;

import javax.annotation.Nullable;

/**
 * Somebody is guarding: hits from the front are reduced by the stance. Read on the damage path by
 * {@link Defend}, the one place a guard reduces anything.
 *
 * <pre>
 * { "Guard": 0.5 }
 * { "Guard": { "Amount": "0.5 - 0.02 * Level", "Angle": 100, "StaminaPerHit": 6,
 *              "OnBlock": [ { "Sound": "SFX_Shield_Block" } ], "OnBreak": [ { "Stun": 1 } ] } }
 * </pre>
 *
 * <ul>
 * <li>Raised inside a cast it lasts while that cast runs ({@code Hold}, default true): no
 *     {@code EndGuard} to put in every ending. {@code { "ClearStatus": "Guard" }} drops it early.</li>
 * <li>{@link #apply} is the only arithmetic, clamped into {@code [0, incoming]}, so no mode and no
 *     authored number can turn a guard into an amplifier.</li>
 * <li>Host adjustments go through {@link DefenceListener#guarded}, never a second reduction.</li>
 * </ul>
 */
public final class Guard extends Held
{
    /** How {@link #amount} answers a hit. */
    public enum Mode
    {
        /** {@code incoming x amount}: 0.5 halves, 0 negates. */
        Multiply,
        /** {@code incoming - amount}: flat points off. */
        Subtract,
        /** {@code amount}, whatever arrived. */
        Set,
        /** {@code min(incoming, amount)}: a ceiling per blow. */
        Cap;

        @Nullable
        public static Mode of(@Nullable String authored)
        {
            if (authored == null || authored.isEmpty()) return Multiply;
            for (Mode m : values())
            {
                if (m.name().equalsIgnoreCase(authored)) return m;
            }
            return null;
        }
    }

    Mode mode = Mode.Multiply;
    float amount = 0.5f;
    /** Degrees off dead-ahead a hit may arrive from and still be guarded. */
    float angle = 100f;
    /** Taken from {@link #stat} per guarded hit, before the reduction; a hit that cannot be paid breaks the guard. */
    float costPerHit;
    /** Stat index {@link #costPerHit} comes out of; -1 for none. */
    int stat = -1;
    Reactions reactions = Reactions.NONE;

    public static Guard raised(Mode mode, float amount, float angle, float costPerHit, int stat, Reactions reactions)
    {
        Guard g = new Guard();
        g.mode = mode;
        g.amount = amount;
        g.angle = angle;
        g.costPerHit = Math.max(0f, costPerHit);
        g.stat = stat;
        g.reactions = reactions;
        return g;
    }

    /** What is left of {@code incoming} after the stance, in {@code [0, incoming]}. */
    public float apply(float incoming)
    {
        if (incoming <= 0f) return incoming;
        float guarded = switch (mode)
        {
            case Multiply -> incoming * amount;
            case Subtract -> incoming - amount;
            case Set -> amount;
            case Cap -> Math.min(incoming, amount);
        };
        return Math.clamp(guarded, 0f, incoming);
    }

    public Mode mode() {
        return mode;
    }

    public float amount() {
        return amount;
    }

    public float angle() {
        return angle;
    }

    public float costPerHit() {
        return costPerHit;
    }

    public int stat() {
        return stat;
    }

    public Reactions reactions() {
        return reactions;
    }

    @Override
    public Component<EntityStore> clone()
    {
        Guard g = raised(mode, amount, angle, costPerHit, stat, reactions);
        return copyHeld(g);
    }

    @Override
    public String toString() {
        return "Guard{" + mode + " " + amount + ", " + angle + "deg}";
    }
}
