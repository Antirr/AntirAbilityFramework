package me.antir.abilityframework.builtin.ability7.expr;

/**
 * The parsed form of a formula. Names are already resolved when a node is built (the scope answers
 * during parsing), so a node tree never holds a string the runtime has to look up. A bundle param is
 * resolved to the AST of its argument, which is how constants fold through an inlined bundle.
 */
public sealed interface Node
{
    DepClass dep();

    record Num(float value) implements Node
    {
        @Override
        public DepClass dep() {
            return DepClass.CONST;
        }
    }

    record Sym(Symbol symbol) implements Node
    {
        @Override
        public DepClass dep() {
            return symbol.dep();
        }
    }

    /** {@code op} is one of {@link Opcode#NEG}, {@link Opcode#NOT}. */
    record Unary(int op, Node a) implements Node
    {
        @Override
        public DepClass dep() {
            return a.dep();
        }
    }

    record Binary(int op, Node a, Node b) implements Node
    {
        @Override
        public DepClass dep() {
            return a.dep().max(b.dep());
        }
    }

    record Ternary(Node cond, Node a, Node b) implements Node
    {
        @Override
        public DepClass dep() {
            return cond.dep().max(a.dep()).max(b.dep());
        }
    }

    /** A math builtin; {@code fn} is one of the {@code Opcode.FN_*} opcodes. */
    record Call(int fn, Node[] args) implements Node
    {
        @Override
        public DepClass dep()
        {
            DepClass d = DepClass.CONST;
            for (Node arg : args) d = d.max(arg.dep());
            return d;
        }
    }

    /** A per-level table, indexed by {@code index} (normally Level) and clamped. Levels start at 1. */
    record Table(float[] values, Node index) implements Node
    {
        @Override
        public DepClass dep() {
            return index.dep().max(DepClass.LEVEL);
        }
    }

    /** {@code curve(x, x0, y0, x1, y1, ...)}: piecewise linear over constant points. */
    record Curve(float[] points, Node x) implements Node
    {
        @Override
        public DepClass dep() {
            return x.dep();
        }
    }
}
