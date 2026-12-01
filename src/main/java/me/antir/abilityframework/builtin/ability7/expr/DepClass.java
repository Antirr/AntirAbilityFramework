package me.antir.abilityframework.builtin.ability7.expr;

/**
 * When an expression's value can change, cheapest first. An expression's class is the highest class
 * of anything it reads, and decides where it is evaluated:
 * <ul>
 *     <li>{@link #CONST} folds to a number at compile time.</li>
 *     <li>{@link #LEVEL} folds to a per-level table at bake.</li>
 *     <li>{@link #BAKE} runs once per bake (modifiers, config).</li>
 *     <li>{@link #CAST} and later run at runtime.</li>
 * </ul>
 */
public enum DepClass
{
    CONST, LEVEL, BAKE, CAST, LIVE, TARGET;

    public DepClass max(DepClass other) {
        return other.ordinal() > ordinal() ? other : this;
    }

    public boolean atMost(DepClass other) {
        return ordinal() <= other.ordinal();
    }
}
