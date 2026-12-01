package me.antir.abilityframework.builtin.ability7.expr;

/**
 * VM opcodes. An instruction is one int: opcode in the low 8 bits, operand in the rest.
 */
public final class Opcode
{
    private Opcode() {}

    public static final int CONST = 1;
    public static final int LOAD = 2;
    public static final int NEG = 3;
    public static final int NOT = 4;
    public static final int ADD = 5;
    public static final int SUB = 6;
    public static final int MUL = 7;
    public static final int DIV = 8;
    public static final int MOD = 9;
    public static final int POW = 10;
    public static final int LT = 11;
    public static final int LE = 12;
    public static final int GT = 13;
    public static final int GE = 14;
    public static final int EQ = 15;
    public static final int NE = 16;
    /** Pops; jumps when zero. */
    public static final int JZ = 17;
    public static final int JMP = 18;
    /** Peeks; when zero leaves 0 and jumps, otherwise pops. The left half of {@code &&}. */
    public static final int AND_JZ = 19;
    /** Peeks; when non-zero leaves 1 and jumps, otherwise pops. The left half of {@code ||}. */
    public static final int OR_JNZ = 20;
    /** Normalises the top to 0 or 1. */
    public static final int BOOL = 21;
    /** Pops an index; pushes {@code consts[operand + 1 + clamp(index - 1, 0, n - 1)]}, n = consts[operand]. */
    public static final int TABLE = 22;
    /** Pops x; piecewise linear over {@code n = consts[operand]} points following it. */
    public static final int CURVE = 23;

    public static final int FN_MIN = 32;
    public static final int FN_MAX = 33;
    public static final int FN_CLAMP = 34;
    public static final int FN_LERP = 35;
    public static final int FN_FLOOR = 36;
    public static final int FN_CEIL = 37;
    public static final int FN_ROUND = 38;
    public static final int FN_ABS = 39;
    public static final int FN_SQRT = 40;
    public static final int FN_POW = 41;
    public static final int FN_SIGN = 42;
    public static final int FN_STEP = 43;

    public static int encode(int op, int operand) {
        return op | (operand << 8);
    }

    /** Arity of a math builtin, or -1 when {@code fn} is not one. */
    public static int arity(int fn)
    {
        return switch (fn)
        {
            case FN_FLOOR, FN_CEIL, FN_ROUND, FN_ABS, FN_SQRT, FN_SIGN -> 1;
            case FN_MIN, FN_MAX, FN_POW, FN_STEP -> 2;
            case FN_CLAMP, FN_LERP -> 3;
            default -> -1;
        };
    }

    /** Opcode of a math builtin by name, or -1. */
    public static int function(String name)
    {
        return switch (name)
        {
            case "min" -> FN_MIN;
            case "max" -> FN_MAX;
            case "clamp" -> FN_CLAMP;
            case "lerp" -> FN_LERP;
            case "floor" -> FN_FLOOR;
            case "ceil" -> FN_CEIL;
            case "round" -> FN_ROUND;
            case "abs" -> FN_ABS;
            case "sqrt" -> FN_SQRT;
            case "pow" -> FN_POW;
            case "sign" -> FN_SIGN;
            case "step" -> FN_STEP;
            default -> -1;
        };
    }

    /** Applies a pure binary operator; shared by the VM and constant folding so they cannot disagree. */
    public static float binary(int op, float a, float b)
    {
        return switch (op)
        {
            case ADD -> a + b;
            case SUB -> a - b;
            case MUL -> a * b;
            case DIV -> b == 0f ? 0f : a / b;
            case MOD -> b == 0f ? 0f : a % b;
            case POW -> (float) Math.pow(a, b);
            case LT -> a < b ? 1f : 0f;
            case LE -> a <= b ? 1f : 0f;
            case GT -> a > b ? 1f : 0f;
            case GE -> a >= b ? 1f : 0f;
            case EQ -> a == b ? 1f : 0f;
            case NE -> a != b ? 1f : 0f;
            default -> throw new IllegalStateException("not a binary op: " + op);
        };
    }

    public static float call(int fn, float a, float b, float c)
    {
        return switch (fn)
        {
            case FN_MIN -> Math.min(a, b);
            case FN_MAX -> Math.max(a, b);
            case FN_CLAMP -> a < b ? b : (a > c ? c : a);
            case FN_LERP -> a + (b - a) * c;
            case FN_FLOOR -> (float) Math.floor(a);
            case FN_CEIL -> (float) Math.ceil(a);
            case FN_ROUND -> (float) Math.round(a);
            case FN_ABS -> Math.abs(a);
            case FN_SQRT -> a <= 0f ? 0f : (float) Math.sqrt(a);
            case FN_POW -> (float) Math.pow(a, b);
            case FN_SIGN -> Math.signum(a);
            case FN_STEP -> b >= a ? 1f : 0f;
            default -> throw new IllegalStateException("not a function: " + fn);
        };
    }

    public static float table(float[] values, float index)
    {
        int i = (int) index - 1;
        if (i < 0) i = 0;
        if (i >= values.length) i = values.length - 1;
        return values[i];
    }

    /** {@code points} = x0, y0, x1, y1, ... with ascending x. Clamped at both ends. */
    public static float curve(float[] points, int offset, int count, float x)
    {
        if (count == 0) return 0f;
        if (x <= points[offset]) return points[offset + 1];
        for (int i = 1; i < count; i++)
        {
            int p = offset + i * 2;
            float x1 = points[p];
            if (x <= x1)
            {
                float x0 = points[p - 2], y0 = points[p - 1], y1 = points[p + 1];
                return x1 == x0 ? y1 : y0 + (y1 - y0) * (x - x0) / (x1 - x0);
            }
        }
        return points[offset + (count - 1) * 2 + 1];
    }
}
