package me.antir.abilityframework.builtin.ability7.expr;

/**
 * Where an expression reads its names. The effect context implements it for runtime reads, the bake
 * implements it for param folding. One per thread, never allocated per evaluation.
 */
public interface ExprEnv
{
    float load(Symbol symbol);

    /** A scratch stack of at least {@link Expr#STACK_SIZE} floats, owned by the environment. */
    float[] stack();
}
