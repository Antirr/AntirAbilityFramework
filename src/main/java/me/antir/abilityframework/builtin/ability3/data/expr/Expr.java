package me.antir.abilityframework.builtin.ability3.data.expr;

/**
 * Tiny, pure, deterministic expression language for level scaling (design doc 4.3) and
 * runtime calculators. Functions: floor ceil round min max clamp abs pow sqrt lerp.
 * Parsed once at load; evaluation is allocation-free.
 *
 * <p>Variables are declared at parse time: {@link #parse(String)} provides the classic
 * {@code level}/{@code maxLevel} pair, while {@link #parse(String, String[])} accepts an
 * arbitrary ordered name list. Evaluation binds values positionally via {@link #eval(double[])};
 * the caller owns (and may reuse) the env array.
 */
public final class Expr
{
    private static final String[] DEFAULT_VARS = {"level", "maxLevel"};

    private final Node root;
    private final String source;
    private final int varCount;

    private Expr(Node root, String source, int varCount)
    {
        this.root = root;
        this.source = source;
        this.varCount = varCount;
    }

    /**
     * Parses with the standard scaling variables {@code level} and {@code maxLevel}.
     * @throws IllegalArgumentException with a human-readable message on syntax errors.
     */
    public static Expr parse(String source) {
        return parse(source, DEFAULT_VARS);
    }

    /**
     * Parses with an explicit ordered variable list; identifiers (and function names) match
     * verbatim (case-sensitive). Slot {@code i} of the {@link #eval(double[])} env binds
     * {@code varNames[i]}.
     * @throws IllegalArgumentException with a human-readable message on syntax errors.
     */
    public static Expr parse(String source, String[] varNames)
    {
        return new Expr(new Parser(source, varNames).parseRoot(), source, varNames.length);
    }

    /** Convenience for the standard {@code level}/{@code maxLevel} form. May allocate; bake-time only. */
    public double eval(double level, double maxLevel) {
        return root.eval(new double[] {level, maxLevel});
    }

    /** Allocation-free evaluation; {@code env.length} must cover every declared variable. */
    public double eval(double[] env) {
        return root.eval(env);
    }

    /** Number of declared variables (the minimum env length for {@link #eval(double[])}). */
    public int varCount() {
        return varCount;
    }

    @Override
    public String toString() {
        return source;
    }

    private interface Node
    {
        double eval(double[] env);
    }

    private static final class Parser
    {
        private final String src;
        private final String[] varNames;
        private int pos;

        Parser(String src, String[] varNames)
        {
            this.src = src;
            this.varNames = varNames;
        }

        Node parseRoot()
        {
            Node node = parseAdditive();
            skipWhitespace();
            if (pos < src.length()) throw error("unexpected '" + src.charAt(pos) + "'");
            return node;
        }

        private Node parseAdditive()
        {
            Node left = parseMultiplicative();
            while (true) {
                skipWhitespace();
                if (consume('+')) {
                    Node l = left, r = parseMultiplicative();
                    left = env -> l.eval(env) + r.eval(env);
                } else if (consume('-')) {
                    Node l = left, r = parseMultiplicative();
                    left = env -> l.eval(env) - r.eval(env);
                } else {
                    return left;
                }
            }
        }

        private Node parseMultiplicative()
        {
            Node left = parseUnary();
            while (true) {
                skipWhitespace();
                if (consume('*')) {
                    Node l = left, r = parseUnary();
                    left = env -> l.eval(env) * r.eval(env);
                } else if (consume('/')) {
                    Node l = left, r = parseUnary();
                    left = env -> l.eval(env) / r.eval(env);
                } else if (consume('%')) {
                    Node l = left, r = parseUnary();
                    left = env -> l.eval(env) % r.eval(env);
                } else {
                    return left;
                }
            }
        }

        private Node parseUnary()
        {
            skipWhitespace();
            if (consume('-')) {
                Node inner = parseUnary();
                return env -> -inner.eval(env);
            }
            return parsePrimary();
        }

        private Node parsePrimary()
        {
            skipWhitespace();
            if (pos >= src.length()) throw error("unexpected end of expression");
            char c = src.charAt(pos);
            if (c == '(') {
                pos++;
                Node inner = parseAdditive();
                expect(')');
                return inner;
            }
            if (Character.isDigit(c) || c == '.') return parseNumber();
            if (Character.isLetter(c) || c == '_') return parseIdentifier();
            throw error("unexpected '" + c + "'");
        }

        private Node parseNumber()
        {
            int start = pos;
            while (pos < src.length() && (Character.isDigit(src.charAt(pos)) || src.charAt(pos) == '.')) {
                pos++;
            }
            double value;
            try {
                value = Double.parseDouble(src.substring(start, pos));
            } catch (NumberFormatException e) {
                throw error("invalid number '" + src.substring(start, pos) + "'");
            }
            double v = value;
            return env -> v;
        }

        private Node parseIdentifier()
        {
            int start = pos;
            while (pos < src.length() && (Character.isLetterOrDigit(src.charAt(pos)) || src.charAt(pos) == '_')) {
                pos++;
            }
            String name = src.substring(start, pos);
            skipWhitespace();
            if (pos < src.length() && src.charAt(pos) == '(') {
                pos++;
                return parseCall(name);
            }
            for (int i = 0; i < varNames.length; i++) {
                if (varNames[i].equals(name)) {
                    int slot = i;
                    return env -> env[slot];
                }
            }
            throw error("unknown variable '" + name + "' (expected " + String.join(", ", varNames) + ")");
        }

        private Node parseCall(String name)
        {
            Node[] args = parseArgs();
            return switch (name) {
                case "floor" -> fn1(name, args, Math::floor);
                case "ceil" -> fn1(name, args, Math::ceil);
                case "round" -> fn1(name, args, a -> (double) Math.round(a));
                case "abs" -> fn1(name, args, Math::abs);
                case "sqrt" -> fn1(name, args, Math::sqrt);
                case "min" -> fn2(name, args, Math::min);
                case "max" -> fn2(name, args, Math::max);
                case "pow" -> fn2(name, args, Math::pow);
                case "clamp" -> fn3(name, args, (v, lo, hi) -> Math.max(lo, Math.min(hi, v)));
                case "lerp" -> fn3(name, args, (a, b, t) -> a + (b - a) * t);
                default -> throw error("unknown function '" + name + "'");
            };
        }

        private Node[] parseArgs()
        {
            skipWhitespace();
            if (consume(')')) return new Node[0];
            java.util.List<Node> args = new java.util.ArrayList<>(3);
            while (true) {
                args.add(parseAdditive());
                skipWhitespace();
                if (consume(')')) return args.toArray(new Node[0]);
                expect(',');
            }
        }

        private Node fn1(String name, Node[] args, java.util.function.DoubleUnaryOperator op)
        {
            checkArgs(name, args, 1);
            Node a = args[0];
            return env -> op.applyAsDouble(a.eval(env));
        }

        private Node fn2(String name, Node[] args, java.util.function.DoubleBinaryOperator op)
        {
            checkArgs(name, args, 2);
            Node a = args[0], b = args[1];
            return env -> op.applyAsDouble(a.eval(env), b.eval(env));
        }

        private interface Ternary
        {
            double apply(double a, double b, double c);
        }

        private Node fn3(String name, Node[] args, Ternary op)
        {
            checkArgs(name, args, 3);
            Node a = args[0], b = args[1], c = args[2];
            return env -> op.apply(a.eval(env), b.eval(env), c.eval(env));
        }

        private void checkArgs(String name, Node[] args, int expected)
        {
            if (args.length != expected) throw error(name + " expects " + expected + " argument(s), got " + args.length);
        }

        private void skipWhitespace()
        {
            while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) {
                pos++;
            }
        }

        private boolean consume(char c)
        {
            if (pos < src.length() && src.charAt(pos) == c) {
                pos++;
                return true;
            }
            return false;
        }

        private void expect(char c)
        {
            skipWhitespace();
            if (!consume(c)) throw error("expected '" + c + "'");
        }

        private IllegalArgumentException error(String message) {
            return new IllegalArgumentException("expression error at index " + pos + " in \"" + src + "\": " + message);
        }
    }
}
