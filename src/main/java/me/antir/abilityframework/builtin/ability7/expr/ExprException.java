package me.antir.abilityframework.builtin.ability7.expr;

/** A formula that does not compile. Always a load error, never a silent 0 (principle 7). */
public final class ExprException extends RuntimeException
{
    public ExprException(String message) {
        super(message);
    }

    public static ExprException at(String source, int pos, String message) {
        return new ExprException(message + " at " + pos + " in '" + source + "'");
    }
}
