package me.antir.abilityframework.builtin.attributes.data.clamp;

import com.hypixel.hytale.codec.lookup.CodecMapCodec;

import java.util.OptionalDouble;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeValue;

/**
 * Bounds the computed effective value of an {@link EntityAttributeType}.
 * Applied after the full two-phase formula inside {@link EntityAttributeValue#evaluateValue}.
 *
 * <p>All clamping is expressed exclusively through the bound — attributes without a bound are
 * entirely unclamped. Registered implementations: {@code "None"}, {@code "Range"}.
 */
public interface IAttributeBound
{
    CodecMapCodec<IAttributeBound> CODEC = new CodecMapCodec<>("Type", false);

    double clamp(double value);

    /**
     * One of this bound's own numbers, by name — {@code "Min"} and {@code "Max"} for a
     * {@link RangeBound}, whatever a custom implementation chooses to expose.
     *
     * <p>The point is that a bound is an open extension point ({@link #CODEC} is a codec map), so
     * anything reading a bound's numbers cannot switch on the concrete type without going stale the
     * first time somebody registers a new one. A bound knows its own values; this is how it says so.
     *
     * <p>{@link OptionalDouble#empty()} — the default — means "I have no such number", which is
     * distinct from having one that happens to be zero.
     */
    default OptionalDouble get(String key) {
        return OptionalDouble.empty();
    }
}
