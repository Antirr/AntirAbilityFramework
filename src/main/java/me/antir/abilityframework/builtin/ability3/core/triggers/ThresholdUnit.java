package me.antir.abilityframework.builtin.ability3.core.triggers;

import com.hypixel.hytale.codec.codecs.EnumCodec;

/**
 * How a threshold trigger reads its bound: a raw amount, or a fraction of the value's max
 * in [0,1]. Shared by {@link OnStatThresholdTrigger} (engine stats) and
 * {@link OnAttributeThresholdTrigger} (AntirAttributes attributes).
 */
public enum ThresholdUnit
{
    /** The threshold is an absolute value (e.g. Below 10). */
    ABSOLUTE,
    /** The threshold is a fraction of the value's max in [0,1] (e.g. Below 0.2 = under 20%). */
    PERCENT;

    public static final EnumCodec<ThresholdUnit> CODEC = new EnumCodec<>(ThresholdUnit.class);
}
