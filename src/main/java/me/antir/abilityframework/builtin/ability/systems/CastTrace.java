package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.logger.HytaleLogger;

/**
 * A switchable trace of what happens to one press, from the button to the resolved move. Every way a
 * press can come to nothing is silent by design, so a dead key and a working key look alike without it.
 * Logs through {@link HytaleLogger}; off by default and gated on one static read.
 */
public final class CastTrace
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    private static volatile boolean enabled;

    private CastTrace() {}

    /** Flips tracing and returns the new state. */
    public static boolean toggle()
    {
        enabled = !enabled;
        return enabled;
    }

    /** Sets tracing outright; {@code /ability debug} drives it. */
    public static void setEnabled(boolean on) {
        enabled = on;
    }

    public static boolean enabled() {
        return enabled;
    }

    /**
     * One line, printf-style. Logged at WARNING so it shows without changing log levels; it is opt-in
     * anyway.
     */
    public static void log(String format, Object... args)
    {
        if (!enabled) return;

        // Formatted here and passed as one value: Flogger's log() has fixed-arity overloads, so a
        // forwarded varargs array binds to log(String, Object) and every later placeholder is missing.
        LOGGER.atWarning().log("cast-trace: %s", String.format(format, args));
    }
}
