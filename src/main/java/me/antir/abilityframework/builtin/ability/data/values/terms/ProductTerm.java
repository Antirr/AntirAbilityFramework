package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;
import me.antir.abilityframework.builtin.ability.data.values.Value;

import javax.annotation.Nullable;

/**
 * Two sub-expressions multiplied or divided, e.g. {@code "@Damage * Stat.Strength"}. A {@link Value}
 * must stay {@code base + sum of coeff x term} to bake, stage and be modified, so a product of two
 * live inputs becomes a term rather than an expression tree. Its stage is the later of its sides.
 *
 * <p>Only minted when needed: a product of level-settled sides folds to a per-level table, and a
 * constant side folds into the coefficient.
 */
public final class ProductTerm implements Term
{
    public static final byte MULTIPLY = 0;
    public static final byte DIVIDE = 1;

    /** One side: a linear combination like a {@link Value}'s, so a bracketed sum can be a side. */
    public static final class Linear
    {
        private final float base;
        private final int[] termIds;
        private final float[] coefficients;

        public Linear(float base, int[] termIds, float[] coefficients)
        {
            this.base = base;
            this.termIds = termIds != null ? termIds : new int[0];
            this.coefficients = coefficients != null ? coefficients : new float[0];
        }

        public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
        {
            double total = this.base;
            for (int i = 0; i < this.termIds.length; i++)
                total += (double) this.coefficients[i] * AbilityVocabulary.term(this.termIds[i]).value(context, entityRef);
            return (float) total;
        }

        public int[] termIds() {
            return this.termIds;
        }

        public float[] coefficients() {
            return this.coefficients;
        }
    }

    private final Linear left;
    private final Linear right;
    private final byte op;
    private final Stage stage;

    public ProductTerm(Linear left, Linear right, byte op)
    {
        this.left = left;
        this.right = right;
        this.op = op;
        this.stage = AbilityVocabulary.stageOf(left.termIds(), false)
            .max(AbilityVocabulary.stageOf(right.termIds(), false));
    }

    @Override
    public Stage getStage() {
        return this.stage;
    }

    // ======================== SHAPE ========================
    // For the damage split only: it digs out a caster attribute that a product has swallowed.
    public Linear left() {
        return this.left;
    }

    public Linear right() {
        return this.right;
    }

    public boolean isDivide() {
        return this.op == DIVIDE;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        float a = this.left.value(context, entityRef);
        float b = this.right.value(context, entityRef);
        if (this.op != DIVIDE) return a * b;

        // A live divisor can be zero; answer 0 rather than an infinity that propagates.
        return b == 0.0f ? 0.0f : a / b;
    }

    @Override
    public String toString() {
        return "product[" + this.stage + (this.op == DIVIDE ? " /" : " *") + "]";
    }
}
