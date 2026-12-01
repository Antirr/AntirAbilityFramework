package me.antir.abilityframework.castbench;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Turns one mode's samples into a result line, and a finished run into a summary. */
final class CastBenchReport
{
    private CastBenchReport() {}

    record Result(CastBenchState.Mode mode, int entities, int samples,
                  double castAvgMs, double castP95Ms, double castMaxMs,
                  double tickAvgMs, double tickP95Ms,
                  double castsPerSec, double movesPerSec, double reusePct,
                  double allocKbPerTick, double avgActive, double avgPresent) {}

    static Result result(CastBenchState s, long allocBytes, int tps)
    {
        int n = Math.max(1, s.samples);
        long[] cast = new long[n];
        for (int i = 0; i < s.samples; i++) cast[i] = s.driverNs[i] + s.castNs[i];
        long[] tick = Arrays.copyOf(s.tickNs, n);
        Arrays.sort(cast);
        Arrays.sort(tick);

        double seconds = n / (double) Math.max(1, tps);
        long moves = s.adds + s.removes;
        long starts = s.adds + s.reuses;
        double present = s.mode().toggle() ? s.presentSum / (double) n : s.config.entities();
        return new Result(s.mode(), s.config.entities(), s.samples,
                ms(mean(cast)), ms(pct(cast, 0.95)), ms(cast[n - 1]),
                ms(mean(tick)), ms(pct(tick, 0.95)),
                s.casts / seconds, moves / seconds, starts == 0 ? 0 : 100.0 * s.reuses / starts,
                allocBytes < 0 ? -1 : allocBytes / 1024.0 / n,
                s.activeSum / (double) n, present);
    }

    static String header()
    {
        return String.format(Locale.ROOT, "%-14s %9s %9s %9s %9s %9s %9s %8s %10s %9s",
                "mode", "cast avg", "cast p95", "cast max", "tick avg", "casts/s", "moves/s", "reuse", "alloc/tick", "present");
    }

    static String line(Result r)
    {
        return String.format(Locale.ROOT, "%-14s %7.3fms %7.3fms %7.3fms %7.2fms %9.0f %9.0f %7.1f%% %8s %9.0f",
                r.mode().name(), r.castAvgMs(), r.castP95Ms(), r.castMaxMs(), r.tickAvgMs(),
                r.castsPerSec(), r.movesPerSec(), r.reusePct(),
                r.allocKbPerTick() < 0 ? "n/a" : String.format(Locale.ROOT, "%.1fKB", r.allocKbPerTick()),
                r.avgPresent());
    }

    static List<String> summary(CastBenchState s)
    {
        // Best (lowest cast avg) result per mode: min-of-rounds is the least noisy estimator.
        Map<String, Result> best = new LinkedHashMap<>();
        for (Result r : s.results)
            best.merge(r.mode().name(), r, (a, b) -> b.castAvgMs() < a.castAvgMs() ? b : a);

        List<String> out = new ArrayList<>();
        Result first = s.results.isEmpty() ? null : s.results.get(0);
        out.add(String.format(Locale.ROOT, "— Cast holder bench: %,d casters, %d ballast, %d sampled ticks x %d round(s), avg %.0f casting at once —",
                s.config.entities(), s.config.ballast(), s.config.sampleTicks(), s.config.rounds(),
                first == null ? 0 : first.avgActive()));
        out.add(header());
        for (Result r : best.values()) out.add(line(r));

        Result base = best.values().stream().filter(r -> !r.mode().toggle()).findFirst().orElse(null);
        if (base != null)
        {
            for (Result r : best.values())
            {
                if (r == base) continue;
                out.add(String.format(Locale.ROOT, "%s vs %s: cast cost x%.2f, whole tick %+.3fms",
                        r.mode().name(), base.mode().name(), r.castAvgMs() / Math.max(1e-9, base.castAvgMs()),
                        r.tickAvgMs() - base.tickAvgMs()));
            }
        }
        out.add("cast = start handler + cast tick system, command-buffer flushes (archetype moves) included. "
                + "moves/s = component adds + removes. alloc = world-thread bytes, all systems.");
        return out;
    }

    private static double mean(long[] v)
    {
        double sum = 0;
        for (long x : v) sum += x;
        return sum / v.length;
    }

    private static long pct(long[] sorted, double p) {
        return sorted[Math.min(sorted.length - 1, (int) Math.ceil(p * sorted.length) - 1)];
    }

    private static double ms(double ns) {
        return ns / 1.0e6;
    }
}
