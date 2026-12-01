package me.antir.abilityframework.builtin.ability7.expr;

/**
 * A compiled expression, specialised by shape. Most real formulas are a constant, one name, or
 * {@code a + b·x}, and never enter the interpreter.
 */
public abstract sealed class Expr permits Expr.Const, Expr.Slot, Expr.Linear, Expr.Program
{
    public static final int STACK_SIZE = 32;

    public static final Expr ZERO = new Const(0f, "0");
    public static final Expr ONE = new Const(1f, "1");

    protected final String source;
    protected final DepClass dep;

    protected Expr(String source, DepClass dep)
    {
        this.source = source;
        this.dep = dep;
    }

    public abstract float eval(ExprEnv env);

    public boolean test(ExprEnv env) {
        return eval(env) != 0f;
    }

    public DepClass dep() {
        return dep;
    }

    public String source() {
        return source;
    }

    public boolean isConst() {
        return false;
    }

    /** The value of a {@link Const}; anything else is an error to ask. */
    public float constValue() {
        throw new IllegalStateException("'" + source + "' is not constant");
    }

    @Override
    public String toString() {
        return source;
    }

    public static Expr of(float value) {
        return value == 0f ? ZERO : value == 1f ? ONE : new Const(value, Float.toString(value));
    }

    public static final class Const extends Expr
    {
        private final float value;

        Const(float value, String source)
        {
            super(source, DepClass.CONST);
            this.value = value;
        }

        @Override
        public float eval(ExprEnv env) {
            return value;
        }

        @Override
        public boolean isConst() {
            return true;
        }

        @Override
        public float constValue() {
            return value;
        }
    }

    public static final class Slot extends Expr
    {
        private final Symbol symbol;

        Slot(Symbol symbol, String source)
        {
            super(source, symbol.dep());
            this.symbol = symbol;
        }

        @Override
        public float eval(ExprEnv env) {
            return env.load(symbol);
        }

        public Symbol symbol() {
            return symbol;
        }
    }

    public static final class Linear extends Expr
    {
        private final float a;
        private final float b;
        private final Symbol symbol;

        Linear(float a, float b, Symbol symbol, String source)
        {
            super(source, symbol.dep());
            this.a = a;
            this.b = b;
            this.symbol = symbol;
        }

        @Override
        public float eval(ExprEnv env) {
            return a + b * env.load(symbol);
        }
    }

    public static final class Program extends Expr
    {
        private final int[] code;
        private final float[] consts;
        private final Symbol[] symbols;

        Program(int[] code, float[] consts, Symbol[] symbols, DepClass dep, String source)
        {
            super(source, dep);
            this.code = code;
            this.consts = consts;
            this.symbols = symbols;
        }

        @Override
        public float eval(ExprEnv env) {
            return Vm.run(code, consts, symbols, env);
        }

        public int length() {
            return code.length;
        }
    }
}
