package me.antir.abilityframework.builtin.attributes.data;

import com.hypixel.hytale.codec.codecs.EnumCodec;

import javax.annotation.Nonnull;

/**
 * The numeric storage width of an {@link EntityAttributeType}'s per-entity value.
 *
 * <p>Chosen per attribute type at definition time (JSON key {@code "ValueType"}, default
 * {@link #FLOAT}). Drives which {@link EntityAttributeValue} subclass is instantiated for that
 * type:
 * <ul>
 *   <li>{@link #FLOAT} — {@code float} storage (~7 significant digits, exact integers to 2^24).
 *       The right default for bounded gameplay stats (0–100 scales, percentages, small
 *       multipliers) — half the per-value memory of {@code DOUBLE}.</li>
 *   <li>{@link #DOUBLE} — {@code double} storage (exact integers to 2^53). Use only for
 *       attributes that genuinely need the range/precision: currency totals, lifetime
 *       accumulators, extreme power-scaling.</li>
 * </ul>
 *
 * <p>The public read/write API ({@link EntityAttributeValue#getValue()},
 * {@code EntityAttributeMap}, {@code AttributeService}) is uniformly {@code double} regardless of
 * kind; {@code FLOAT}-backed values simply store the narrowed result. The kind affects storage
 * width only, not the interface.
 */
public enum NumericKind
{
    FLOAT
    {
        @Override
        @Nonnull
        public EntityAttributeValue create() { return new FloatAttributeValue(); }
    },
    DOUBLE
    {
        @Override
        @Nonnull
        public EntityAttributeValue create() { return new DoubleAttributeValue(); }
    };

    /** Creates an empty value backed by this kind's storage width. */
    @Nonnull
    public abstract EntityAttributeValue create();

    public static final EnumCodec<NumericKind> CODEC =
            new EnumCodec<>(NumericKind.class, EnumCodec.EnumStyle.CAMEL_CASE);
}
