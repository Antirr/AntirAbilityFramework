package me.antir.abilityframework.builtin.attributes.data.clamp;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;

import java.util.OptionalDouble;

/** Bounds the effective value to {@code [min, max]}. */
public class RangeBound implements IAttributeBound
{
    public static final BuilderCodec<RangeBound> CODEC;

    private double min = 0.0;
    private double max = Double.MAX_VALUE;

    public RangeBound() {}

    public RangeBound(double min, double max)
    {
        this.min = min;
        this.max = max;
    }

    @Override
    public double clamp(double value) { return Math.max(min, Math.min(max, value)); }

    public double getMin() { return min; }
    public double getMax() { return max; }

    /** Exposes {@code "Min"} and {@code "Max"} to anything reading a bound generically. */
    @Override
    public OptionalDouble get(String key)
    {
        if (KEY_MIN.equals(key)) return OptionalDouble.of(min);
        if (KEY_MAX.equals(key)) return OptionalDouble.of(max);
        return OptionalDouble.empty();
    }

    public static final String KEY_MIN = "Min";
    public static final String KEY_MAX = "Max";

    static
    {
        CODEC = BuilderCodec
                .builder(RangeBound.class, RangeBound::new)
                .append(new KeyedCodec<>("Min", Codec.DOUBLE),
                        (c, v) -> c.min = v != null ? v : 0.0, c -> c.min).add()
                .append(new KeyedCodec<>("Max", Codec.DOUBLE),
                        (c, v) -> c.max = v != null ? v : Double.MAX_VALUE, c -> c.max).add()
                .build();
    }
}
