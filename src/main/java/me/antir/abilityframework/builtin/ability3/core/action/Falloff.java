package me.antir.abilityframework.builtin.ability3.core.action;

import com.hypixel.hytale.codec.codecs.EnumCodec;

/**
 * Radial distance falloff shared by the impulse actions (ApplyImpulse, Pull). The shape
 * runs 1 at the center down to 0 at the rim; {@code None} is flat.
 */
public enum Falloff
{
    None,
    Linear,
    InverseSquare;

    public static final EnumCodec<Falloff> CODEC = new EnumCodec<>(Falloff.class);

    /** Scale for an entity at {@code distance} from the center of a field reaching {@code range}. */
    public double scale(double distance, double range)
    {
        double t = Math.max(0.0, 1.0 - distance / range);
        return switch (this)
        {
            case None -> 1.0;
            case Linear -> t;
            case InverseSquare -> t * t;
        };
    }
}
