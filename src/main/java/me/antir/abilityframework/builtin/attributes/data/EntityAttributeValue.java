package me.antir.abilityframework.builtin.attributes.data;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import com.hypixel.hytale.codec.lookup.CodecMapCodec;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import me.antir.abilityframework.builtin.attributes.data.AttributeModifier.ModifierOp;
import me.antir.abilityframework.builtin.attributes.data.AttributeModifier.ModifierTarget;
import me.antir.abilityframework.builtin.attributes.data.clamp.IAttributeBound;
import me.antir.abilityframework.builtin.attributes.data.clamp.RangeBound;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collections;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.function.Supplier;

/**
 * Per-entity runtime state for a single attribute. Parallel to Hytale's {@code EntityStatValue}.
 *
 * <h3>Storage kind</h3>
 * Abstract over numeric width: {@link FloatAttributeValue} stores {@code float}, and
 * {@link DoubleAttributeValue} stores {@code double}. The kind is chosen per
 * {@link EntityAttributeType} (see {@link NumericKind}). The public API here is uniformly
 * {@code double} — {@code float}-backed values simply narrow on store. This keeps small,
 * bounded attributes cheap (4-byte fields) while letting currency/accumulator-style attributes
 * opt into full {@code double} range, all behind one interface and one dense value array.
 *
 * <h3>Value model</h3>
 * {@code base} is the permanent foundation. {@code current} is the live value that everything
 * reads via {@link #getValue()}. {@link #recalculate} computes the two-phase formula and writes
 * the result to {@code current}. Pool-like fill levels are managed directly via
 * {@link #setCurrent} — recalculate is not called on those attributes by the framework.
 *
 * <h3>Formula (two-phase)</h3>
 * <b>Phase 1:</b> {@link AttributeModifier.ModifierTarget#BASE} modifiers applied to {@code base}
 * in the map's calculation order → effective base.<br>
 * <b>Phase 2:</b> {@link AttributeModifier.ModifierTarget#VALUE} modifiers applied to the
 * effective base → result, then bounded by {@link #getBound()}.
 *
 * <h3>Memory</h3>
 * The {@code modifiers} map is allocated lazily on first {@link #putModifier} — attributes with no
 * modifiers (the common case) hold a {@code null} reference instead of an empty hash map.
 * {@code typeId} is not stored; it is derived from {@code index} via the asset map.
 *
 * <h3>Persistence</h3>
 * {@code base}, {@code current}, {@code modifiers}, and {@code bound} are persisted. Each value is
 * self-describing: the polymorphic {@link #CODEC} writes a {@code "Kind"} discriminator so a value
 * deserializes directly as the right subclass. {@code index} is transient (resolved via
 * {@link #synchronizeAsset} after load).
 */
public abstract class EntityAttributeValue
{
    public static final EntityAttributeValue[] EMPTY_ARRAY = new EntityAttributeValue[0];

    /**
     * Polymorphic value codec keyed by {@code "Kind"}. Subclass codecs are registered in
     * {@code AttributesModule} ({@code "Float"} → {@link FloatAttributeValue},
     * {@code "Double"} → {@link DoubleAttributeValue}).
     */
    public static final CodecMapCodec<EntityAttributeValue> CODEC = new CodecMapCodec<>("Kind", false);

    /** Shared read-only view returned by {@link #getModifiers()} when no modifiers are present. */
    private static final Map<String, AttributeModifier> EMPTY_MODIFIERS = Collections.emptyMap();

    private int index = Integer.MIN_VALUE;
    @Nullable private Map<String, AttributeModifier> modifiers = null;
    @Nullable private IAttributeBound bound = null;

    protected EntityAttributeValue() {}

    /**
     * Initialises a freshly created value for {@code type} at {@code index}: base and current set
     * to the type default, bound set to the type's bound. Called by
     * {@link EntityAttributeType#createValue(int)} after construction (kept out of the constructor
     * so the overridable storage accessors run only on a fully constructed instance).
     */
    void init(int index, @Nonnull EntityAttributeType type)
    {
        this.index = index;
        storeBase(type.getDefaultValue());
        storeCurrent(type.getDefaultValue());
        this.bound = type.getBound();
    }

    // ── Storage (subclass-specific width) ───────────────────────────────────────
    /** The stored base, widened to {@code double}. */
    public abstract double getBase();
    /** The stored current value, widened to {@code double}. */
    public abstract double getCurrent();
    /** Stores the base (narrowing for {@code float}-backed values). */
    protected abstract void storeBase(double value);
    /** Stores the current value (narrowing for {@code float}-backed values). */
    protected abstract void storeCurrent(double value);
    /** This value's storage kind. */
    @Nonnull
    public abstract NumericKind getKind();

    /** Updates the transient index after deserialization or asset map reorganisation. */
    public void synchronizeAsset(int index, @Nonnull EntityAttributeType type)
    {
        this.index = index;
        if (this.bound == null) this.bound = type.getBound();
    }

    // ── Recalculation ─────────────────────────────────────────────────────────
    /**
     * Computes the two-phase formula and returns the result without modifying state.
     * Uses this attribute's own bound ({@link #getBound()}).
     * Use the overload with an explicit bound only when no type is assigned (e.g. unit tests).
     */
    public double evaluateValue(@Nonnull ModifierOp[] order)
    {
        return evaluateValue(bound, order);
    }

    /** Overload with an explicit bound — for unit tests or cases without a type assigned. */
    public double evaluateValue(@Nullable IAttributeBound bound, @Nonnull ModifierOp[] order)
    {
        double baseAddSum = 0.0, baseMulProd = 1.0, baseOverride = Double.NaN;
        boolean hasBaseOverride = false;
        double valAddSum  = 0.0, valMulProd  = 1.0, valOverride  = Double.NaN;
        boolean hasValOverride  = false;

        if (modifiers != null)
        {
            for (AttributeModifier mod : modifiers.values())
            {
                double amount = mod.getAmount();
                if (mod.getTarget() == AttributeModifier.ModifierTarget.BASE)
                {
                    switch (mod.getOp())
                    {
                        case ADDITIVE       -> baseAddSum  += amount;
                        case MULTIPLICATIVE -> baseMulProd *= (1.0 + amount);
                        case OVERRIDE       -> { baseOverride = amount; hasBaseOverride = true; }
                    }
                }
                else
                {
                    switch (mod.getOp())
                    {
                        case ADDITIVE       -> valAddSum  += amount;
                        case MULTIPLICATIVE -> valMulProd *= (1.0 + amount);
                        case OVERRIDE       -> { valOverride = amount; hasValOverride = true; }
                    }
                }
            }
        }

        double effectiveBase = getBase();
        for (ModifierOp op : order)
        {
            switch (op)
            {
                case ADDITIVE       -> effectiveBase += baseAddSum;
                case MULTIPLICATIVE -> effectiveBase *= baseMulProd;
                case OVERRIDE       -> { if (hasBaseOverride) effectiveBase = baseOverride; }
            }
        }

        double result = effectiveBase;
        for (ModifierOp op : order)
        {
            switch (op)
            {
                case ADDITIVE       -> result += valAddSum;
                case MULTIPLICATIVE -> result *= valMulProd;
                case OVERRIDE       -> { /* VALUE override is applied AFTER the clamp — see below */ }
            }
        }

        double clamped = bound != null ? bound.clamp(result) : result;

        // A VALUE OVERRIDE is the "overcharge" seam: it replaces the value <em>after</em> clamping so it
        // can sit above the bound's max ({@link #asPercent} then reports &gt;100 %). This is the only path
        // past the ceiling; ADDITIVE/MULTIPLICATIVE VALUE modifiers stay inside the clamp. BASE overrides
        // remain clamped — they flow through {@code effectiveBase} above, not here.
        return hasValOverride ? valOverride : clamped;
    }

    /**
     * Recomputes the formula and sets {@code current} to the result.
     * Any clamping is handled exclusively by the attribute's {@link IAttributeBound}.
     */
    public void recalculate(@Nonnull ModifierOp[] order)
    {
        storeCurrent(evaluateValue(order));
    }

    /** Overload with an explicit bound — for unit tests or cases without a type assigned. */
    public void recalculate(@Nullable IAttributeBound bound, @Nonnull ModifierOp[] order)
    {
        storeCurrent(evaluateValue(bound, order));
    }

    /**
     * Sets {@code current} to the full formula result, overwriting any previous direct mutations.
     * Use on spawn and respawn to start at full capacity.
     */
    public void recalculateToFull(@Nonnull ModifierOp[] order)
    {
        storeCurrent(evaluateValue(order));
    }

    /** Overload with an explicit bound — for unit tests or cases without a type assigned. */
    public void recalculateToFull(@Nullable IAttributeBound bound, @Nonnull ModifierOp[] order)
    {
        storeCurrent(evaluateValue(bound, order));
    }

    // ── Value ─────────────────────────────────────────────────────────────────

    public double getValue() { return getCurrent(); }

    /** The string id of this attribute's type, derived from {@link #getIndex()} via the asset map. */
    @Nullable
    public String getTypeId()
    {
        if (index < 0) return null;
        EntityAttributeType type = EntityAttributeType.get(index);
        return type != null ? type.getId() : null;
    }

    public int getIndex() { return index; }

    // ── Percent / overcharge ──────────────────────────────────────────────────

    /**
     * This value as a fraction of its {@link RangeBound} capacity: {@code (value - min) / (max - min)}.
     * Returns {@link OptionalDouble#empty()} when the attribute has no {@link RangeBound} (there is no
     * capacity to measure against). The result exceeds {@code 1.0} exactly when a VALUE-target
     * {@code OVERRIDE} "overcharge" modifier has pushed the value past max (see {@link #evaluateValue}).
     */
    @Nonnull
    public OptionalDouble asPercent()
    {
        RangeBound rb = getBound(RangeBound.class);
        if (rb == null) return OptionalDouble.empty();
        double min = rb.getMin(), max = rb.getMax();
        if (max <= min) return OptionalDouble.of(0.0);
        return OptionalDouble.of((getValue() - min) / (max - min));
    }

    /**
     * True when a VALUE-target {@code OVERRIDE} modifier is present — the "overcharge" state that lifts
     * the value above the bound's max. Adjust actions refuse to nudge the value while this holds, so the
     * override remains the sole authority over the value until it is removed.
     */
    public boolean hasValueOverride()
    {
        if (modifiers == null) return false;
        for (AttributeModifier mod : modifiers.values())
            if (mod.getTarget() == ModifierTarget.VALUE && mod.getOp() == ModifierOp.OVERRIDE) return true;
        return false;
    }

    // ── Bound ─────────────────────────────────────────────────────────────────

    /** Returns this attribute's bound, or {@code null} if no bounding is active. */
    @Nullable
    public IAttributeBound getBound() { return bound; }

    /**
     * Returns this attribute's bound cast to {@code type}, or {@code null} if it is absent
     * or a different implementation.
     */
    @Nullable
    @SuppressWarnings("unchecked")
    public <T extends IAttributeBound> T getBound(@Nonnull Class<T> type)
    {
        return type.isInstance(bound) ? (T) bound : null;
    }

    public void setBound(@Nullable IAttributeBound bound) { this.bound = bound; }

    // ── Base ──────────────────────────────────────────────────────────────────

    public void setBase(double value)    { storeBase(value); }
    public void adjustBase(double delta) { storeBase(getBase() + delta); }

    /**
     * Applies an {@link AttributeModifier.ApplicationType#INSTANT} modifier using the modifier's
     * target and op, without touching the modifier map.
     *
     * <p>BASE target: op applied to {@code base}. Caller must recalculate afterwards.
     * VALUE target: op applied directly to {@code current}. No recalculation needed.
     *
     * @return the value of the targeted field <em>before</em> this change
     */
    public double applyInstant(@Nonnull AttributeModifier mod)
    {
        if (mod.getTarget() == AttributeModifier.ModifierTarget.BASE)
        {
            double oldBase = getBase();
            switch (mod.getOp())
            {
                case ADDITIVE       -> storeBase(oldBase + mod.getAmount());
                case MULTIPLICATIVE -> storeBase(oldBase * (1.0 + mod.getAmount()));
                case OVERRIDE       -> storeBase(mod.getAmount());
            }
            return oldBase;
        }
        else // VALUE target — apply directly to current
        {
            double oldCurrent = getCurrent();
            switch (mod.getOp())
            {
                case ADDITIVE       -> storeCurrent(oldCurrent + mod.getAmount());
                case MULTIPLICATIVE -> storeCurrent(oldCurrent * (1.0 + mod.getAmount()));
                case OVERRIDE       -> storeCurrent(mod.getAmount());
            }
            return oldCurrent;
        }
    }

    // ── Pool current (direct mutation) ────────────────────────────────────────

    public void setCurrent(double value, double effectiveMax)
    {
        storeCurrent(Math.max(0.0, Math.min(value, effectiveMax)));
    }

    public void setCurrentRaw(double value) { storeCurrent(value); }

    // ── Modifiers ─────────────────────────────────────────────────────────────

    public void putModifier(@Nonnull String key, @Nonnull AttributeModifier modifier)
    {
        if (modifiers == null) modifiers = new Object2ObjectOpenHashMap<>();
        modifiers.put(key, modifier);
    }

    public void removeModifier(@Nonnull String key)
    {
        if (modifiers != null) modifiers.remove(key);
    }

    public void clearModifiers()
    {
        if (modifiers != null) modifiers.clear();
    }

    /**
     * Removes only the modifiers declaring {@code persistence}, leaving the rest in place.
     *
     * @return {@code true} if anything was removed
     */
    public boolean clearModifiers(@Nonnull AttributeModifier.PersistenceType persistence)
    {
        if (modifiers == null || modifiers.isEmpty()) return false;
        return modifiers.values().removeIf(mod -> mod.getPersistence() == persistence);
    }

    @Nullable
    public AttributeModifier getModifier(@Nonnull String key)
    {
        return modifiers != null ? modifiers.get(key) : null;
    }

    public boolean hasModifier(@Nonnull String key)
    {
        return modifiers != null && modifiers.containsKey(key);
    }

    /** Returns the modifier map, or a shared read-only empty map if none have been added. */
    @Nonnull
    public Map<String, AttributeModifier> getModifiers()
    {
        return modifiers != null ? modifiers : EMPTY_MODIFIERS;
    }

    /** Codec setter — stores the map, collapsing {@code null}/empty to {@code null} (lazy). */
    protected void assignModifiers(@Nullable Map<String, AttributeModifier> value)
    {
        this.modifiers = (value != null && !value.isEmpty()) ? value : null;
    }

    // ── Clone ─────────────────────────────────────────────────────────────────
    /** Deep-copies this value, preserving its storage kind. */
    @Nonnull
    public EntityAttributeValue clone()
    {
        EntityAttributeValue copy = getKind().create();
        copy.index     = this.index;
        copy.bound     = this.bound;
        copy.modifiers = this.modifiers != null ? new Object2ObjectOpenHashMap<>(this.modifiers) : null;
        copy.storeBase(getBase());
        copy.storeCurrent(getCurrent());
        return copy;
    }

    /**
     * Builds the shared field codec (Base, Current, Modifiers, Bound) for a concrete subclass.
     * Both subclasses serialize identically through the {@code double} accessors; only the storage
     * width differs. Registered under the subclass's kind in {@link #CODEC}.
     */
    @Nonnull
    static <T extends EntityAttributeValue> BuilderCodec<T> buildKindCodec(@Nonnull Class<T> type,
                                                                          @Nonnull Supplier<T> factory)
    {
        return BuilderCodec
                .builder(type, factory)
                .append(new KeyedCodec<>("Base", Codec.DOUBLE),
                        (T a, Double v) -> a.storeBase(v != null ? v : 0.0), EntityAttributeValue::getBase).add()
                .append(new KeyedCodec<>("Current", Codec.DOUBLE),
                        (T a, Double v) -> a.storeCurrent(v != null ? v : 0.0), EntityAttributeValue::getCurrent).add()
                .append(new KeyedCodec<>("Modifiers",
                                // unmodifiable=false: MapCodec's default WRAPS the decoded map, and this one
                                // is mutated live (putModifier on a loaded attribute would throw otherwise).
                                new MapCodec<>(AttributeModifier.CODEC, Object2ObjectOpenHashMap::new, false)),
                        (T a, Map<String, AttributeModifier> v) -> a.assignModifiers(v),
                        EntityAttributeValue::getModifiers).add()
                .append(new KeyedCodec<>("Bound", IAttributeBound.CODEC),
                        (T a, IAttributeBound v) -> a.setBound(v), a -> a.getBound()).add()
                .build();
    }
}
