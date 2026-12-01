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
 * A function of one to three sub-expressions, at least one of them live, e.g.
 * {@code "clamp(Stat.Percent.CursedEnergy, 0, 1)"}. Like {@link ProductTerm}, it keeps a
 * {@link Value} linear in its terms: the non-linear part is itself a term.
 *
 * <ul>
 * <li>When every argument settles by level, the compiler folds the call to a per-level table and
 *     this class is never reached.</li>
 * <li>{@code floor}/{@code ceil}/{@code round} are fold-only in the compiler (a step must not move
 *     mid-cast), so they are not ops here.</li>
 * </ul>
 */
public final class FunctionTerm implements Term
{
    public static final byte ABS = 0;
    public static final byte SQRT = 1;
    public static final byte MIN = 2;
    public static final byte MAX = 3;
    public static final byte POW = 4;
    public static final byte CLAMP = 5;
    public static final byte LERP = 6;

    private static final int[] ARITY = { 1, 1, 2, 2, 2, 3, 3 };

    private static final String[] NAMES = { "abs", "sqrt", "min", "max", "pow", "clamp", "lerp" };

    /** The op a name denotes, or -1. */
    public static byte opOf(String name)
    {
        for (byte op = 0; op < NAMES.length; op++)
        {
            if (NAMES[op].equals(name)) return op;
        }
        return -1;
    }

    public static int arityOf(byte op) {
        return ARITY[op];
    }

    /** Applies {@code op} to already-evaluated arguments. Shared with the compiler's fold path. */
    public static double apply(byte op, double[] args)
    {
        return switch (op)
        {
            case ABS -> Math.abs(args[0]);
            // Zero rather than NaN: a NaN would propagate into whatever reads it.
            case SQRT -> args[0] <= 0.0 ? 0.0 : Math.sqrt(args[0]);
            case MIN -> Math.min(args[0], args[1]);
            case MAX -> Math.max(args[0], args[1]);
            case POW -> {
                double result = Math.pow(args[0], args[1]);
                yield Double.isFinite(result) ? result : 0.0;
            }
            // Tolerates swapped bounds, since Lo and Hi may themselves be live.
            case CLAMP -> Math.min(Math.max(args[0], Math.min(args[1], args[2])), Math.max(args[1], args[2]));
            default -> args[0] + (args[1] - args[0]) * args[2];
        };
    }

    private final ProductTerm.Linear[] args;
    private final byte op;
    private final Stage stage;

    public FunctionTerm(ProductTerm.Linear[] args, byte op)
    {
        this.args = args;
        this.op = op;

        Stage latest = Stage.CONST;
        for (ProductTerm.Linear arg : args)
            latest = latest.max(AbilityVocabulary.stageOf(arg.termIds(), false));
        this.stage = latest;
    }

    @Override
    public Stage getStage() {
        return this.stage;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        double[] evaluated = new double[this.args.length];
        for (int i = 0; i < this.args.length; i++)
            evaluated[i] = this.args[i].value(context, entityRef);
        return (float) apply(this.op, evaluated);
    }

    @Override
    public String toString() {
        return "function[" + NAMES[this.op] + " " + this.stage + "]";
    }
}
