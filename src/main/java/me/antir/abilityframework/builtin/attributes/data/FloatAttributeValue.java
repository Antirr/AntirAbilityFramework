package me.antir.abilityframework.builtin.attributes.data;

import com.hypixel.hytale.codec.builder.BuilderCodec;

import javax.annotation.Nonnull;

/**
 * {@code float}-backed {@link EntityAttributeValue} — the default storage kind ({@link NumericKind#FLOAT}).
 *
 * <p>Half the per-value field memory of {@link DoubleAttributeValue} (~7 significant digits, exact
 * integers to 2^24). The right choice for bounded gameplay stats; the formula still computes in
 * {@code double} and narrows on store.
 */
public final class FloatAttributeValue extends EntityAttributeValue
{
    public static final BuilderCodec<FloatAttributeValue> CODEC =
            buildKindCodec(FloatAttributeValue.class, FloatAttributeValue::new);

    private float base;
    private float current;

    public FloatAttributeValue() {}

    @Override
    public double getBase() { return base; }

    @Override
    public double getCurrent() { return current; }

    @Override
    protected void storeBase(double value) { this.base = (float) value; }

    @Override
    protected void storeCurrent(double value) { this.current = (float) value; }

    @Override
    @Nonnull
    public NumericKind getKind() { return NumericKind.FLOAT; }
}
