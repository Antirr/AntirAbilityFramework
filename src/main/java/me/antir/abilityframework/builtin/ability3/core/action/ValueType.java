package me.antir.abilityframework.builtin.ability3.core.action;

import com.hypixel.hytale.codec.codecs.EnumCodec;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;

/**
 * Which numeric axis of {@link AbilityData} a value verb touches:
 * {@code Float} (the double axis — cooldowns, modes, accumulators) or {@code Int} (the exact-integer
 * axis — counters, bitmasks). Default {@code Float}.
 */
public enum ValueType
{
    Float,
    Int;

    public static final EnumCodec<ValueType> CODEC = new EnumCodec<>(ValueType.class);
}
