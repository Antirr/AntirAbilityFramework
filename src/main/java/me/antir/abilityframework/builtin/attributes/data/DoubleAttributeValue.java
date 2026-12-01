package me.antir.abilityframework.builtin.attributes.data;

import com.hypixel.hytale.codec.builder.BuilderCodec;

import javax.annotation.Nonnull;

/**
 * {@code double}-backed {@link EntityAttributeValue} ({@link NumericKind#DOUBLE}).
 *
 * <p>Exact integers to 2^53. Use for attributes that genuinely need the range/precision —
 * currency totals, lifetime accumulators, extreme power-scaling.
 */
public final class DoubleAttributeValue extends EntityAttributeValue
{
    public static final BuilderCodec<DoubleAttributeValue> CODEC =
            buildKindCodec(DoubleAttributeValue.class, DoubleAttributeValue::new);

    private double base;
    private double current;

    public DoubleAttributeValue() {}

    @Override
    public double getBase() { return base; }

    @Override
    public double getCurrent() { return current; }

    @Override
    protected void storeBase(double value) { this.base = value; }

    @Override
    protected void storeCurrent(double value) { this.current = value; }

    @Override
    @Nonnull
    public NumericKind getKind() { return NumericKind.DOUBLE; }
}
