package me.antir.abilityframework.builtin.ability.data.values;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;

import javax.annotation.Nullable;

/**
 * Two {@link Value}s and a comparison: the framework's only boolean form ({@code Value} stays
 * float-only). Authored as a string such as {@code "$Charge >= @MinTier"}, parsed once at compile.
 */
public final class Predicate
{
    public static final byte LT = 0;
    public static final byte LE = 1;
    public static final byte GT = 2;
    public static final byte GE = 3;
    public static final byte EQ = 4;
    public static final byte NE = 5;

    public static final byte UNKNOWN_OP = -1;

    private final Value left;
    private final byte op;
    private final Value right;

    public Predicate(Value left, byte op, Value right)
    {
        this.left = left;
        this.op = op;
        this.right = right;
    }

    /** Always true: what a guard with nothing authored compiles to. */
    public static Predicate always() {
        return new Predicate(Value.constant(0.0f), GE, Value.constant(0.0f));
    }

    /** Link time only. */
    public static byte op(@Nullable String symbol)
    {
        if (symbol == null) return UNKNOWN_OP;
        return switch (symbol)
        {
            case "<" -> LT;
            case "<=", "=<" -> LE;
            case ">" -> GT;
            case ">=", "=>" -> GE;
            case "==", "=" -> EQ;
            case "!=", "<>" -> NE;
            default -> UNKNOWN_OP;
        };
    }

    public static String symbol(byte op)
    {
        return switch (op)
        {
            case LT -> "<";
            case LE -> "<=";
            case GT -> ">";
            case GE -> ">=";
            case EQ -> "==";
            case NE -> "!=";
            default -> "?";
        };
    }

    /**
     * Whether this is a bare positive read of one term ({@code { "If": "Marker.Blue_Fists" }}), the
     * shape the compiler desugars a bare read into. A negated read ({@code "!Held.Controlled"}) does
     * not count: it is a guard, not a toggle question.
     */
    public boolean isTruthTest() {
        return this.op == GT && this.left.isBareTerm() && this.right.isConstantZero();
    }

    public boolean test(AbilityContext ctx) {
        return test(ctx, null);
    }

    /** Float equality is exact on purpose: guards test authored thresholds and counters. */
    public boolean test(AbilityContext ctx, @Nullable Ref<EntityStore> target)
    {
        float a = this.left.get(ctx, target);
        float b = this.right.get(ctx, target);
        return switch (this.op)
        {
            case LT -> a < b;
            case LE -> a <= b;
            case GT -> a > b;
            case GE -> a >= b;
            case EQ -> a == b;
            case NE -> a != b;
            default -> true;
        };
    }

    @Override
    public String toString() {
        return this.left + " " + symbol(this.op) + " " + this.right;
    }
}
