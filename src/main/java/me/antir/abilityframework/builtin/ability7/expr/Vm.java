package me.antir.abilityframework.builtin.ability7.expr;

/**
 * The one interpreter loop. Floats for values, a stack owned by the caller's environment, no
 * allocation.
 */
final class Vm
{
    private Vm() {}

    static float run(int[] code, float[] consts, Symbol[] symbols, ExprEnv env)
    {
        float[] s = env.stack();
        int sp = -1;
        int pc = 0;
        int end = code.length;
        while (pc < end)
        {
            int ins = code[pc++];
            int op = ins & 0xFF;
            int arg = ins >>> 8;
            switch (op)
            {
                case Opcode.CONST -> s[++sp] = consts[arg];
                case Opcode.LOAD -> s[++sp] = env.load(symbols[arg]);
                case Opcode.NEG -> s[sp] = -s[sp];
                case Opcode.NOT -> s[sp] = s[sp] == 0f ? 1f : 0f;
                case Opcode.BOOL -> s[sp] = s[sp] == 0f ? 0f : 1f;
                case Opcode.ADD -> { sp--; s[sp] = s[sp] + s[sp + 1]; }
                case Opcode.SUB -> { sp--; s[sp] = s[sp] - s[sp + 1]; }
                case Opcode.MUL -> { sp--; s[sp] = s[sp] * s[sp + 1]; }
                case Opcode.DIV, Opcode.MOD, Opcode.POW, Opcode.LT, Opcode.LE, Opcode.GT, Opcode.GE, Opcode.EQ, Opcode.NE ->
                {
                    sp--;
                    s[sp] = Opcode.binary(op, s[sp], s[sp + 1]);
                }
                case Opcode.JZ ->
                {
                    if (s[sp--] == 0f) pc = arg;
                }
                case Opcode.JMP -> pc = arg;
                case Opcode.AND_JZ ->
                {
                    if (s[sp] == 0f) pc = arg;
                    else sp--;
                }
                case Opcode.OR_JNZ ->
                {
                    if (s[sp] != 0f)
                    {
                        s[sp] = 1f;
                        pc = arg;
                    }
                    else sp--;
                }
                case Opcode.TABLE ->
                {
                    int n = (int) consts[arg];
                    int i = (int) s[sp] - 1;
                    if (i < 0) i = 0;
                    if (i >= n) i = n - 1;
                    s[sp] = consts[arg + 1 + i];
                }
                case Opcode.CURVE -> s[sp] = Opcode.curve(consts, arg + 1, (int) consts[arg], s[sp]);
                case Opcode.FN_FLOOR, Opcode.FN_CEIL, Opcode.FN_ROUND, Opcode.FN_ABS, Opcode.FN_SQRT, Opcode.FN_SIGN ->
                    s[sp] = Opcode.call(op, s[sp], 0f, 0f);
                case Opcode.FN_MIN, Opcode.FN_MAX, Opcode.FN_POW, Opcode.FN_STEP ->
                {
                    sp--;
                    s[sp] = Opcode.call(op, s[sp], s[sp + 1], 0f);
                }
                case Opcode.FN_CLAMP, Opcode.FN_LERP ->
                {
                    sp -= 2;
                    s[sp] = Opcode.call(op, s[sp], s[sp + 1], s[sp + 2]);
                }
                default -> throw new IllegalStateException("bad opcode " + op);
            }
        }
        return sp >= 0 ? s[sp] : 0f;
    }
}
