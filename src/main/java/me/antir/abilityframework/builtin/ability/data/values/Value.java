package me.antir.abilityframework.builtin.ability.data.values;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.ints.IntSet;
import me.antir.abilityframework.builtin.ability.components.ValueOverridesComponent;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.values.terms.AttributeTerm;
import me.antir.abilityframework.builtin.ability.data.values.terms.ProductTerm;

import javax.annotation.Nullable;

/**
 * Every authored number: {@code base + sum(coeff * term)}, optionally clamped, then passed through
 * live modifiers.
 *
 * <ul>
 * <li>Final with an internal dispatch byte so the shared {@code get} callsite stays monomorphic for
 *     the JIT. Keep variance in data, not subclasses.</li>
 * <li>Stored as float, accumulated in double and narrowed once (stacked multipliers drift in
 *     float).</li>
 * <li>{@link Stage#CONST} to {@link Stage#BUILD} bake to a per-level table (Build modifiers fold into
 *     it); {@link Stage#CAST} reads the cast scratch; {@link Stage#TICK}/{@link Stage#TARGET}
 *     evaluate their terms.</li>
 * </ul>
 */
public final class Value
{
    public static final Value[] EMPTY_ARRAY = new Value[0];

    private static final int[] NO_TERMS = new int[0];
    private static final float[] NO_COEFFS = new float[0];

    // ======================== DISPATCH ========================
    private static final byte D_BAKED = 0;
    /** The scratch is already resolved and overridden. */
    private static final byte D_SCRATCH = 1;
    private static final byte D_EVALUATE = 2;

    /** Clamp at zero. */
    public static final byte F_CLAMP_LOW = 1;
    /** Clamp into {@link #bounds}. */
    public static final byte F_CLAMP_FULL = 2;

    // ======================== IDENTITY ========================
    /** Packed ability/move/field ({@link FieldPath}); always fully concrete. */
    public final long path;
    /** Projected tag mask. Mutable only for {@link TagBits#reproject} at load. */
    public long tags;
    /** For a matcher whose tags could not be projected. */
    @Nullable
    private final IntSet nativeTags;

    // ======================== BINDING ========================
    /** Not read on the hot path; {@link #dispatch} is. */
    public final Stage stage;
    private final byte dispatch;
    private final byte flags;
    /** Cast scratch slot for a {@link Stage#CAST} value; -1 otherwise. */
    private final int scratchIndex;

    // ======================== PAYLOAD ========================
    /** Index 0 = level 1. Non-null exactly when {@link #dispatch} is baked. */
    @Nullable
    private final float[] baked;
    private final int[] termId;
    private final float[] termCoeff;
    private final float base;
    /** {@code [min, max]}, only for a two-sided clamp. */
    @Nullable
    private final float[] bounds;

    private Value(long path, long tags, @Nullable IntSet nativeTags, Stage stage, int scratchIndex,
                  @Nullable float[] baked, int[] termId, float[] termCoeff, float base,
                  byte flags, @Nullable float[] bounds)
    {
        this.path = path;
        this.tags = tags;
        this.nativeTags = nativeTags;
        this.stage = stage;
        this.scratchIndex = scratchIndex;
        this.baked = baked;
        this.termId = termId != null ? termId : NO_TERMS;
        this.termCoeff = termCoeff != null ? termCoeff : NO_COEFFS;
        this.base = base;
        this.flags = flags;
        this.bounds = bounds;
        this.dispatch = stage.isBaked() ? D_BAKED : (stage == Stage.CAST ? D_SCRATCH : D_EVALUATE);
    }

    // ======================== CONSTRUCTION ========================
    /**
     * A compiler fallback belonging to no field, so no modifier can reach it. Authored scalars must
     * use {@link #constant(long, long, IntSet, float)} or modifiers would skip them.
     */
    public static Value constant(float amount) {
        return constant(FieldPath.NONE, TagBits.ANY, null, amount);
    }

    /** An authored scalar, carrying the field it was authored under. */
    public static Value constant(long path, long tags, @Nullable IntSet nativeTags, float amount)
    {
        return new Value(path, tags, nativeTags, Stage.CONST, -1,
            new float[] { amount }, NO_TERMS, NO_COEFFS, amount, (byte) 0, null);
    }

    /** A per-level table for {@link Stage#CONST} through {@link Stage#BUILD}. */
    public static Value baked(long path, long tags, @Nullable IntSet nativeTags, Stage stage,
                              float[] levels, byte flags, @Nullable float[] bounds)
    {
        if (!stage.isBaked()) throw new IllegalArgumentException("stage " + stage + " does not bake");
        return new Value(path, tags, nativeTags, stage, -1, levels, NO_TERMS, NO_COEFFS,
            levels.length > 0 ? levels[0] : 0.0f, flags, bounds);
    }

    /** {@link Stage#CAST} and later. {@code scratchIndex} is ignored unless CAST. */
    public static Value runtime(long path, long tags, @Nullable IntSet nativeTags, Stage stage,
                                int scratchIndex, float base, int[] termId, float[] termCoeff,
                                byte flags, @Nullable float[] bounds)
    {
        if (stage.isBaked()) throw new IllegalArgumentException("stage " + stage + " bakes; use baked()");
        return new Value(path, tags, nativeTags, stage, stage == Stage.CAST ? scratchIndex : -1,
            null, termId, termCoeff, base, flags, bounds);
    }

    // ======================== READING ========================
    /**
     * The subject for {@code Target} terms comes from the context's seeded target (bound by a loop's
     * {@code beginTarget} or a damage reaction), so verbs need not thread it through.
     */
    public float get(AbilityContext ctx)
    {
        switch (this.dispatch)
        {
            case D_BAKED:
                return override(ctx, bakedAt(ctx.getLevel()));
            case D_SCRATCH:
                return ctx.scratch[this.scratchIndex];
            default:
                return override(ctx, clamp(evaluate(ctx, ctx.getSeededTarget())));
        }
    }

    /** For a caller holding a subject the context does not (a sweep filter per candidate). */
    public float get(AbilityContext ctx, @Nullable Ref<EntityStore> target)
    {
        if (this.stage != Stage.TARGET) return get(ctx);
        return override(ctx, clamp(evaluate(ctx, target != null ? target : ctx.getSeededTarget())));
    }

    /** Full resolution ignoring the scratch: fills the scratch, and serves readouts. */
    public float resolveNow(AbilityContext ctx, @Nullable Ref<EntityStore> target)
    {
        if (this.dispatch == D_BAKED) return override(ctx, bakedAt(ctx.getLevel()));
        return override(ctx, clamp(evaluate(ctx, target)));
    }

    /** Level is clamped into the table at both ends. */
    public float bakedAt(int level)
    {
        float[] table = this.baked;
        if (table == null || table.length == 0) return this.base;
        int index = level - 1;
        if (index < 0) index = 0;
        else if (index >= table.length) index = table.length - 1;
        return table[index];
    }

    /**
     * The baked read with live modifiers but no cast (e.g. experience taps). Only valid for a baked
     * value: a runtime one answers its constant part, so callers refuse later stages at compile.
     */
    public float resolveBaked(int level, @Nullable ValueOverridesComponent overrides, long tick, int tps)
    {
        float value = bakedAt(level);
        if (overrides == null || (overrides.bloom & FieldPath.bloomBit(this.path)) == 0L) return value;
        return overrides.apply(this.path, this.tags, this.nativeTags, value, tick, tps);
    }

    // ======================== RESOLUTION ========================
    private float evaluate(AbilityContext ctx, @Nullable Ref<EntityStore> target)
    {
        double value = this.base;
        int[] ids = this.termId;
        float[] coefficients = this.termCoeff;
        for (int i = 0; i < ids.length; i++)
            value += (double) coefficients[i] * AbilityVocabulary.term(ids[i]).value(ctx, target);
        return (float) value;
    }

    /** The bloom check makes the common "no live modifier" case one AND and one branch. */
    private float override(AbilityContext ctx, float value)
    {
        ValueOverridesComponent overrides = ctx.getValueOverrides();
        if (overrides == null || (overrides.bloom & FieldPath.bloomBit(this.path)) == 0L) return value;
        return overrides.apply(this.path, this.tags, this.nativeTags, value, ctx.tick(), ctx.tps());
    }

    private float clamp(float value)
    {
        if (this.flags == 0) return value;
        if ((this.flags & F_CLAMP_FULL) != 0 && this.bounds != null)
        {
            if (value < this.bounds[0]) return this.bounds[0];
            if (value > this.bounds[1]) return this.bounds[1];
            return value;
        }
        return value < 0.0f ? 0.0f : value;
    }

    // ======================== LINK-TIME ========================
    public boolean isBaked() {
        return this.dispatch == D_BAKED;
    }

    public boolean isConstant() {
        return this.stage == Stage.CONST;
    }

    /** Exactly one term with coefficient 1 and no base ({@code "Marker.Blue_Fists"}). */
    public boolean isBareTerm() {
        return this.dispatch != D_BAKED && this.termId.length == 1
            && this.termCoeff[0] == 1.0f && this.base == 0.0f;
    }

    /**
     * The single caster attribute this number is weighted by (read off the compiled terms at link),
     * or -1 for none or more than one. Lets a damage verb attribute a hit to an attribute the
     * authoring ability never declared.
     */
    public int weightingAttribute()
    {
        int found = attributeIn(this.termId);
        return found == AMBIGUOUS ? -1 : found;
    }

    private static final int AMBIGUOUS = -2;

    /**
     * Recurses into {@link ProductTerm}s: {@code "@damage * Attribute.MeleeDamage * @cardMult"}
     * compiles to a product because params are terms, not constants.
     */
    private static int attributeIn(int[] termIds)
    {
        int found = -1;
        for (int id : termIds)
        {
            int index = switch (AbilityVocabulary.term(id))
            {
                case AttributeTerm attribute -> attribute.casterAttributeIndex();
                case ProductTerm product -> merge(attributeIn(product.left().termIds()),
                                                  attributeIn(product.right().termIds()));
                case null, default -> -1;
            };
            found = merge(found, index);
            if (found == AMBIGUOUS) return AMBIGUOUS;
        }
        return found;
    }

    private static int merge(int found, int index)
    {
        if (found == AMBIGUOUS || index == AMBIGUOUS) return AMBIGUOUS;
        if (index < 0) return found;
        if (found < 0) return index;
        return found == index ? found : AMBIGUOUS;
    }

    /**
     * What one point of {@link #weightingAttribute} is worth to this number at this cast (a
     * product's other half is live). Zero when none, or when the number is not linear in it (the
     * attribute sits in a divisor).
     */
    public float weightingCoefficient(AbilityContext ctx)
    {
        int attribute = weightingAttribute();
        if (attribute < 0) return 0.0f;
        return coefficientIn(this.termId, this.termCoeff, attribute, ctx);
    }

    private static float coefficientIn(int[] termIds, float[] coefficients, int attribute, AbilityContext ctx)
    {
        double total = 0.0;
        for (int i = 0; i < termIds.length; i++)
        {
            switch (AbilityVocabulary.term(termIds[i]))
            {
                case AttributeTerm term when term.casterAttributeIndex() == attribute ->
                    total += coefficients[i];
                case ProductTerm product ->
                    total += (double) coefficients[i] * productCoefficient(product, attribute, ctx);
                case null, default -> { }
            }
        }
        return (float) total;
    }

    /** The carrying half's coefficient, scaled by what the other half is worth at this cast. */
    private static float productCoefficient(ProductTerm product, int attribute, AbilityContext ctx)
    {
        boolean inLeft = attributeIn(product.left().termIds()) == attribute;
        boolean inRight = attributeIn(product.right().termIds()) == attribute;

        // Both halves (quadratic) or a divisor (inverse) is not linear in the attribute.
        if (inLeft == inRight) return 0.0f;
        if (inRight && product.isDivide()) return 0.0f;

        ProductTerm.Linear carrier = inLeft ? product.left() : product.right();
        ProductTerm.Linear other = inLeft ? product.right() : product.left();
        // Same subject the number itself was read against.
        float scale = other.value(ctx, ctx.getSeededTarget());
        if (product.isDivide())
        {
            if (scale == 0.0f) return 0.0f;
            scale = 1.0f / scale;
        }
        return scale * coefficientIn(carrier.termIds(), carrier.coefficients(), attribute, ctx);
    }

    /** The right-hand side the compiler desugars a bare read against. */
    public boolean isConstantZero() {
        return this.stage == Stage.CONST && this.base == 0.0f;
    }

    @Nullable
    public IntSet nativeTags() {
        return this.nativeTags;
    }

    /** Load time only, from {@link TagBits#reproject}. */
    public void retag(long tags) {
        this.tags = tags;
    }

    @Override
    public String toString()
    {
        StringBuilder out = new StringBuilder(FieldPath.describe(this.path));
        out.append(' ').append(this.stage);
        if (this.baked != null && this.baked.length > 0)
        {
            out.append(" baked[").append(this.baked[0]);
            if (this.baked.length > 1) out.append("..").append(this.baked[this.baked.length - 1]);
            out.append(']');
        }
        for (int i = 0; i < this.termId.length; i++)
            out.append(" + ").append(this.termCoeff[i]).append('*').append(AbilityVocabulary.termName(this.termId[i]));
        return out.toString();
    }
}
