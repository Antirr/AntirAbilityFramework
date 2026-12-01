package me.antir.abilityframework.builtin.ability3.codec;

import com.hypixel.hytale.logger.HytaleLogger;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.logging.Level;

/**
 * Where {@link DecodeIssue}s go: a running tally plus a bounded sample of recent issues, so a
 * server operator can answer "did anything go wrong loading player data today?" without
 * grepping a log for a message they would have to already know about.
 *
 * <p>Decoding happens off the world thread and for many entities at once, so everything here is
 * concurrent and non-blocking. Reporting an issue must never be able to fail a load — that is
 * the entire point of separating "this document had a problem" from "this document is unreadable".
 *
 * <p>{@link #report} logs at a severity matching the issue, so the existing log pipeline keeps
 * working for anyone who is not asking this class directly.
 */
public final class DecodeReport
{
    /**
     * Lazily created: {@code HytaleLogger} throws unless the Hytale log manager was installed
     * before any logging class initializes, and a diagnostics sink has no business forcing that
     * bootstrap order on whoever touches it first (a decode can happen very early, and tests
     * have no server at all). Holder idiom — initialized on first log, not on class load.
     */
    private static final class Log
    {
        static final HytaleLogger INSTANCE = HytaleLogger.forEnclosingClass();
    }

    /** Keep the newest N issues for inspection; older ones survive only as counters. */
    private static final int SAMPLE_LIMIT = 64;

    private static final AtomicLongArray COUNTS = new AtomicLongArray(DecodeIssue.Severity.values().length);
    private static final CopyOnWriteArrayList<DecodeIssue> SAMPLE = new CopyOnWriteArrayList<>();

    private DecodeReport() {}

    /** Records an issue and logs it. Never throws. */
    public static void report(DecodeIssue issue)
    {
        if (issue == null) return;
        COUNTS.incrementAndGet(issue.severity().ordinal());

        // Bounded ring-ish: drop the oldest once full. A burst of identical issues during a mass
        // load must not grow this without limit.
        SAMPLE.add(issue);
        while (SAMPLE.size() > SAMPLE_LIMIT) SAMPLE.remove(0);

        Level level = switch (issue.severity())
        {
            case MIGRATED -> Level.FINE;
            case REPAIRED -> Level.INFO;
            case DROPPED -> Level.WARNING;
        };
        try
        {
            if (issue.cause() != null) Log.INSTANCE.at(level).withCause(issue.cause()).log("%s", issue);
            else Log.INSTANCE.at(level).log("%s", issue);
        }
        catch (Throwable ignored)
        {
            // Reporting a decode issue must never be able to fail the decode that produced it.
            // The counters above are the durable record; the log line is best-effort.
        }
    }

    /** How many issues of this severity have been recorded since startup. */
    public static long count(DecodeIssue.Severity severity) {
        return COUNTS.get(severity.ordinal());
    }

    /** True when any player data was defaulted rather than loaded — the number that matters. */
    public static boolean hasDataLoss() {
        return count(DecodeIssue.Severity.DROPPED) > 0;
    }

    /** The most recent issues (oldest first), for a diagnostic command or startup summary. */
    public static List<DecodeIssue> recent() {
        return List.copyOf(SAMPLE);
    }

    /** One line for a startup/status summary. */
    public static String summary()
    {
        return "decode issues: "
            + count(DecodeIssue.Severity.MIGRATED) + " migrated, "
            + count(DecodeIssue.Severity.REPAIRED) + " repaired, "
            + count(DecodeIssue.Severity.DROPPED) + " dropped";
    }

    /** Clears counters and samples (tests, or an operator resetting after triage). */
    public static void reset()
    {
        for (int i = 0; i < COUNTS.length(); i++) COUNTS.set(i, 0);
        SAMPLE.clear();
    }
}
