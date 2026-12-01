package me.antir.abilityframework.builtin.ability7.expr;

import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.ints.IntArrayList;

import java.util.ArrayList;
import java.util.List;

/**
 * Formula text to {@link Expr}: parse with names resolved by the scope, fold constants, then pick the
 * cheapest shape ({@code Const}, {@code Slot}, {@code Linear}, {@code Program}).
 *
 * <pre>
 * ternary := or ('?' ternary ':' ternary)?
 * or      := and ('||' and)*
 * and     := eq ('&&' eq)*
 * eq      := cmp (('==' | '!=') cmp)*
 * cmp     := add (('<' | '<=' | '>' | '>=') add)*
 * add     := mul (('+' | '-') mul)*
 * mul     := unary (('*' | '/' | '%') unary)*
 * unary   := ('-' | '!') unary | pow
 * pow     := primary ('^' unary)?
 * primary := number | '(' ternary ')' | '[' numbers ']' | name | name '(' args ')'
 * </pre>
 */
public final class ExprCompiler
{
    private final String src;
    private final Scope scope;
    private int pos;

    private ExprCompiler(String src, Scope scope)
    {
        this.src = src;
        this.scope = scope;
    }

    public static Expr compile(String source, Scope scope) {
        return specialise(fold(parse(source, scope)), source);
    }

    public static Node parse(String source, Scope scope)
    {
        if (source == null || source.isBlank()) throw new ExprException("empty formula");
        ExprCompiler p = new ExprCompiler(source, scope);
        Node n = p.ternary();
        p.skip();
        if (p.pos < source.length()) throw ExprException.at(source, p.pos, "unexpected '" + source.charAt(p.pos) + "'");
        return n;
    }

    /** Compiles an already-parsed node (a bundle argument, a level table). */
    public static Expr compile(Node node, String source) {
        return specialise(fold(node), source);
    }

    // ======================== PARSER ========================
    private Node ternary()
    {
        Node c = or();
        if (!eat('?')) return c;
        Node a = ternary();
        expect(':');
        Node b = ternary();
        return new Node.Ternary(c, a, b);
    }

    private Node or()
    {
        Node a = and();
        while (eat("||")) a = new Node.Binary(-Opcode.OR_JNZ, a, and());
        return a;
    }

    private Node and()
    {
        Node a = eq();
        while (eat("&&")) a = new Node.Binary(-Opcode.AND_JZ, a, eq());
        return a;
    }

    private Node eq()
    {
        Node a = cmp();
        while (true)
        {
            if (eat("==")) a = new Node.Binary(Opcode.EQ, a, cmp());
            else if (eat("!=")) a = new Node.Binary(Opcode.NE, a, cmp());
            else return a;
        }
    }

    private Node cmp()
    {
        Node a = add();
        while (true)
        {
            if (eat("<=")) a = new Node.Binary(Opcode.LE, a, add());
            else if (eat(">=")) a = new Node.Binary(Opcode.GE, a, add());
            else if (eat('<')) a = new Node.Binary(Opcode.LT, a, add());
            else if (eat('>')) a = new Node.Binary(Opcode.GT, a, add());
            else return a;
        }
    }

    private Node add()
    {
        Node a = mul();
        while (true)
        {
            if (eat('+')) a = new Node.Binary(Opcode.ADD, a, mul());
            else if (eat('-')) a = new Node.Binary(Opcode.SUB, a, mul());
            else return a;
        }
    }

    private Node mul()
    {
        Node a = unary();
        while (true)
        {
            if (eat('*')) a = new Node.Binary(Opcode.MUL, a, unary());
            else if (eat('/')) a = new Node.Binary(Opcode.DIV, a, unary());
            else if (eat('%')) a = new Node.Binary(Opcode.MOD, a, unary());
            else return a;
        }
    }

    private Node unary()
    {
        if (eat('-')) return new Node.Unary(Opcode.NEG, unary());
        if (peek() == '!' && peekAt(1) != '=')
        {
            pos++;
            return new Node.Unary(Opcode.NOT, unary());
        }
        return pow();
    }

    private Node pow()
    {
        Node a = primary();
        if (eat('^')) return new Node.Binary(Opcode.POW, a, unary());
        return a;
    }

    private Node primary()
    {
        skip();
        if (pos >= src.length()) throw ExprException.at(src, pos, "unexpected end");
        char c = src.charAt(pos);
        if (c == '(')
        {
            pos++;
            Node n = ternary();
            expect(')');
            return n;
        }
        if (c == '[') return table();
        if (Character.isDigit(c) || c == '.') return new Node.Num(number());
        if (isNameStart(c)) return name();
        throw ExprException.at(src, pos, "unexpected '" + c + "'");
    }

    private Node table()
    {
        expect('[');
        FloatArrayList values = new FloatArrayList();
        if (!eat(']'))
        {
            do
            {
                boolean neg = eat('-');
                skip();
                float v = number();
                values.add(neg ? -v : v);
            }
            while (eat(','));
            expect(']');
        }
        if (values.isEmpty()) throw ExprException.at(src, pos, "empty level table");
        return new Node.Table(values.toFloatArray(), level());
    }

    private Node level()
    {
        Node n = scope.resolve("Level", Symbol.S_SELF);
        if (n == null) throw ExprException.at(src, pos, "a level table needs Level, which this scope does not have");
        return n;
    }

    private Node name()
    {
        int start = pos;
        String path = dottedName();
        int subject = Symbol.S_SELF;
        int dot = path.indexOf('.');
        if (dot > 0)
        {
            int s = subjectOf(path.substring(0, dot));
            if (s >= 0)
            {
                subject = s;
                path = path.substring(dot + 1);
            }
        }

        skip();
        if (peek() == '(')
        {
            pos++;
            int fn = subject == Symbol.S_SELF && path.indexOf('.') < 0 ? Opcode.function(path) : -1;
            if (fn >= 0) return mathCall(fn, path, start);
            if (path.equals("curve")) return curve(start);
            return namedCall(path, subject, start);
        }

        switch (path)
        {
            case "true": return new Node.Num(1f);
            case "false": return new Node.Num(0f);
            case "pi": return new Node.Num((float) Math.PI);
            default: break;
        }

        Node n = scope.resolve(path, subject);
        if (n == null) throw ExprException.at(src, start, "unknown name '" + (subject == Symbol.S_SELF ? "" : Symbol.subjectName(subject) + ".") + path + "'");
        return n;
    }

    private Node mathCall(int fn, String name, int start)
    {
        List<Node> args = new ArrayList<>();
        if (!eat(')'))
        {
            do args.add(ternary());
            while (eat(','));
            expect(')');
        }
        if (args.size() != Opcode.arity(fn)) throw ExprException.at(src, start, name + "() takes " + Opcode.arity(fn) + " arguments, got " + args.size());
        return new Node.Call(fn, args.toArray(Node[]::new));
    }

    private Node curve(int start)
    {
        Node x = ternary();
        FloatArrayList points = new FloatArrayList();
        while (eat(','))
        {
            boolean neg = eat('-');
            skip();
            float v = number();
            points.add(neg ? -v : v);
        }
        expect(')');
        if (points.isEmpty() || points.size() % 2 != 0) throw ExprException.at(src, start, "curve(x, x0, y0, x1, y1, ...) needs constant point pairs");
        return new Node.Curve(points.toFloatArray(), x);
    }

    private Node namedCall(String name, int subject, int start)
    {
        List<String> args = new ArrayList<>();
        if (!eat(')'))
        {
            do
            {
                skip();
                int a = pos;
                while (pos < src.length() && (isNamePart(src.charAt(pos)) || src.charAt(pos) == '.' || src.charAt(pos) == '-')) pos++;
                if (a == pos) throw ExprException.at(src, pos, name + "() takes names as arguments");
                args.add(src.substring(a, pos));
            }
            while (eat(','));
            expect(')');
        }
        Node n = scope.call(name, args.toArray(String[]::new), subject);
        if (n == null) throw ExprException.at(src, start, "unknown function '" + name + "(" + String.join(", ", args) + ")'");
        return n;
    }

    private String dottedName()
    {
        int start = pos;
        while (pos < src.length())
        {
            char c = src.charAt(pos);
            if (isNamePart(c)) pos++;
            else if (c == '.' && pos + 1 < src.length() && isNameStart(src.charAt(pos + 1))) pos++;
            else break;
        }
        return src.substring(start, pos);
    }

    private float number()
    {
        int start = pos;
        while (pos < src.length() && (Character.isDigit(src.charAt(pos)) || src.charAt(pos) == '.')) pos++;
        if (pos < src.length() && (src.charAt(pos) == 'e' || src.charAt(pos) == 'E'))
        {
            pos++;
            if (pos < src.length() && (src.charAt(pos) == '-' || src.charAt(pos) == '+')) pos++;
            while (pos < src.length() && Character.isDigit(src.charAt(pos))) pos++;
        }
        try
        {
            return Float.parseFloat(src.substring(start, pos));
        }
        catch (NumberFormatException e)
        {
            throw ExprException.at(src, start, "bad number");
        }
    }

    private static int subjectOf(String word)
    {
        return switch (word)
        {
            case "Self" -> Symbol.S_SELF;
            case "Owner" -> Symbol.S_OWNER;
            case "Target" -> Symbol.S_TARGET;
            case "Caster" -> Symbol.S_CASTER;
            default -> -1;
        };
    }

    private static boolean isNameStart(char c) {
        return Character.isLetter(c) || c == '_';
    }

    private static boolean isNamePart(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    private void skip()
    {
        while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) pos++;
    }

    private char peek()
    {
        skip();
        return pos < src.length() ? src.charAt(pos) : '\0';
    }

    private char peekAt(int offset) {
        return pos + offset < src.length() ? src.charAt(pos + offset) : '\0';
    }

    private boolean eat(char c)
    {
        if (peek() != c) return false;
        // '<' must not swallow the first half of '<=' and friends; callers try the long forms first.
        pos++;
        return true;
    }

    private boolean eat(String s)
    {
        skip();
        if (!src.startsWith(s, pos)) return false;
        pos += s.length();
        return true;
    }

    private void expect(char c)
    {
        if (!eat(c)) throw ExprException.at(src, pos, "expected '" + c + "'");
    }

    // ======================== FOLDING ========================
    static Node fold(Node n)
    {
        if (n instanceof Node.Unary u)
        {
            Node a = fold(u.a());
            if (a instanceof Node.Num num) return new Node.Num(u.op() == Opcode.NEG ? -num.value() : (num.value() == 0f ? 1f : 0f));
            return new Node.Unary(u.op(), a);
        }
        if (n instanceof Node.Binary b)
        {
            Node a = fold(b.a());
            Node c = fold(b.b());
            if (b.op() < 0)
            {
                // && and ||: fold when the left side alone decides.
                if (a instanceof Node.Num num)
                {
                    boolean truthy = num.value() != 0f;
                    if (b.op() == -Opcode.AND_JZ) return truthy ? bool(c) : new Node.Num(0f);
                    return truthy ? new Node.Num(1f) : bool(c);
                }
                return new Node.Binary(b.op(), a, c);
            }
            if (a instanceof Node.Num x && c instanceof Node.Num y) return new Node.Num(Opcode.binary(b.op(), x.value(), y.value()));
            return new Node.Binary(b.op(), a, c);
        }
        if (n instanceof Node.Ternary t)
        {
            Node c = fold(t.cond());
            if (c instanceof Node.Num num) return fold(num.value() != 0f ? t.a() : t.b());
            return new Node.Ternary(c, fold(t.a()), fold(t.b()));
        }
        if (n instanceof Node.Call call)
        {
            Node[] args = new Node[call.args().length];
            boolean allConst = true;
            for (int i = 0; i < args.length; i++)
            {
                args[i] = fold(call.args()[i]);
                allConst &= args[i] instanceof Node.Num;
            }
            if (allConst)
            {
                float a = args.length > 0 ? ((Node.Num) args[0]).value() : 0f;
                float b = args.length > 1 ? ((Node.Num) args[1]).value() : 0f;
                float c = args.length > 2 ? ((Node.Num) args[2]).value() : 0f;
                return new Node.Num(Opcode.call(call.fn(), a, b, c));
            }
            return new Node.Call(call.fn(), args);
        }
        if (n instanceof Node.Table t)
        {
            Node index = fold(t.index());
            if (index instanceof Node.Num num) return new Node.Num(Opcode.table(t.values(), num.value()));
            if (t.values().length == 1) return new Node.Num(t.values()[0]);
            return new Node.Table(t.values(), index);
        }
        if (n instanceof Node.Curve cv)
        {
            Node x = fold(cv.x());
            if (x instanceof Node.Num num) return new Node.Num(Opcode.curve(cv.points(), 0, cv.points().length / 2, num.value()));
            return new Node.Curve(cv.points(), x);
        }
        return n;
    }

    private static Node bool(Node n) {
        return n instanceof Node.Num num ? new Node.Num(num.value() != 0f ? 1f : 0f) : new Node.Unary(Opcode.NOT, new Node.Unary(Opcode.NOT, n));
    }

    // ======================== SHAPES ========================
    static Expr specialise(Node n, String source)
    {
        if (n instanceof Node.Num num) return new Expr.Const(num.value(), source);
        if (n instanceof Node.Sym sym) return new Expr.Slot(sym.symbol(), source);

        Lin lin = linear(n);
        if (lin != null && lin.symbol != null) return new Expr.Linear(lin.a, lin.b, lin.symbol, source);

        Emitter e = new Emitter();
        e.emit(n);
        return new Expr.Program(e.code.toIntArray(), e.consts.toFloatArray(), e.symbols.toArray(Symbol[]::new), n.dep(), source);
    }

    /** {@code a + b·symbol}, or null when the node is not linear in at most one name. */
    private record Lin(float a, float b, Symbol symbol) {}

    private static Lin linear(Node n)
    {
        if (n instanceof Node.Num num) return new Lin(num.value(), 0f, null);
        if (n instanceof Node.Sym sym) return new Lin(0f, 1f, sym.symbol());
        if (n instanceof Node.Unary u && u.op() == Opcode.NEG)
        {
            Lin a = linear(u.a());
            return a == null ? null : new Lin(-a.a, -a.b, a.symbol);
        }
        if (!(n instanceof Node.Binary b)) return null;

        Lin x = linear(b.a());
        Lin y = linear(b.b());
        if (x == null || y == null) return null;
        switch (b.op())
        {
            case Opcode.ADD, Opcode.SUB ->
            {
                if (x.symbol != null && y.symbol != null && !x.symbol.equals(y.symbol)) return null;
                Symbol s = x.symbol != null ? x.symbol : y.symbol;
                float sign = b.op() == Opcode.ADD ? 1f : -1f;
                return new Lin(x.a + sign * y.a, x.b + sign * y.b, s);
            }
            case Opcode.MUL ->
            {
                if (x.symbol == null) return new Lin(x.a * y.a, x.a * y.b, y.symbol);
                if (y.symbol == null) return new Lin(x.a * y.a, x.b * y.a, x.symbol);
                return null;
            }
            case Opcode.DIV ->
            {
                if (y.symbol != null || y.a == 0f) return null;
                return new Lin(x.a / y.a, x.b / y.a, x.symbol);
            }
            default ->
            {
                return null;
            }
        }
    }

    private static final class Emitter
    {
        final IntArrayList code = new IntArrayList();
        final FloatArrayList consts = new FloatArrayList();
        final List<Symbol> symbols = new ArrayList<>();
        int depth;
        int maxDepth;

        void push(int n)
        {
            depth += n;
            if (depth > maxDepth) maxDepth = depth;
            if (maxDepth > Expr.STACK_SIZE) throw new ExprException("formula nests deeper than " + Expr.STACK_SIZE);
        }

        int constant(float v)
        {
            for (int i = 0; i < consts.size(); i++)
            {
                if (Float.floatToIntBits(consts.getFloat(i)) == Float.floatToIntBits(v)) return i;
            }
            consts.add(v);
            return consts.size() - 1;
        }

        int symbol(Symbol s)
        {
            int i = symbols.indexOf(s);
            if (i >= 0) return i;
            symbols.add(s);
            return symbols.size() - 1;
        }

        void emit(Node n)
        {
            if (n instanceof Node.Num num)
            {
                code.add(Opcode.encode(Opcode.CONST, constant(num.value())));
                push(1);
            }
            else if (n instanceof Node.Sym sym)
            {
                code.add(Opcode.encode(Opcode.LOAD, symbol(sym.symbol())));
                push(1);
            }
            else if (n instanceof Node.Unary u)
            {
                emit(u.a());
                code.add(Opcode.encode(u.op(), 0));
            }
            else if (n instanceof Node.Binary b && b.op() < 0)
            {
                emit(b.a());
                int jump = code.size();
                code.add(0);
                depth--;
                emit(b.b());
                code.add(Opcode.encode(Opcode.BOOL, 0));
                code.set(jump, Opcode.encode(-b.op(), code.size()));
            }
            else if (n instanceof Node.Binary b)
            {
                emit(b.a());
                emit(b.b());
                code.add(Opcode.encode(b.op(), 0));
                depth--;
            }
            else if (n instanceof Node.Ternary t)
            {
                emit(t.cond());
                int jz = code.size();
                code.add(0);
                depth--;
                emit(t.a());
                int jmp = code.size();
                code.add(0);
                depth--;
                code.set(jz, Opcode.encode(Opcode.JZ, code.size()));
                emit(t.b());
                code.set(jmp, Opcode.encode(Opcode.JMP, code.size()));
            }
            else if (n instanceof Node.Call call)
            {
                for (Node arg : call.args()) emit(arg);
                code.add(Opcode.encode(call.fn(), 0));
                depth -= call.args().length - 1;
            }
            else if (n instanceof Node.Table t)
            {
                emit(t.index());
                int at = consts.size();
                consts.add(t.values().length);
                for (float v : t.values()) consts.add(v);
                code.add(Opcode.encode(Opcode.TABLE, at));
            }
            else if (n instanceof Node.Curve cv)
            {
                emit(cv.x());
                int at = consts.size();
                consts.add(cv.points().length / 2);
                for (float v : cv.points()) consts.add(v);
                code.add(Opcode.encode(Opcode.CURVE, at));
            }
        }
    }
}
