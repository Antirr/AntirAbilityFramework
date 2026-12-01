package me.antir.abilityframework.castbench;

import java.util.SplittableRandom;

/**
 * A seeded press schedule, built once per run and replayed identically for every mode. Each entity
 * gets its own timeline: a random first press, a random cast length, then either a quick follow-up
 * (the case lingering is meant to absorb) or an exponential idle gap. Stored bucketed by tick
 * (CSR), so replaying a tick is a slice read.
 */
public final class CastBenchSchedule
{
    public final int ticks;
    /** Presses of tick {@code t} are {@code [tickStart[t], tickStart[t + 1])}. */
    public final int[] tickStart;
    public final int[] entity;
    public final int[] duration;

    private CastBenchSchedule(int ticks, int[] tickStart, int[] entity, int[] duration)
    {
        this.ticks = ticks;
        this.tickStart = tickStart;
        this.entity = entity;
        this.duration = duration;
    }

    public int size() {
        return entity.length;
    }

    public record Params(int entities, int ticks, long seed, double castsPerMinute, double comboChance,
                         int comboGapMax, int minDuration, int maxDuration, int tps) {}

    @FunctionalInterface
    private interface Sink
    {
        void press(int tick, int entity, int duration);
    }

    public static CastBenchSchedule build(Params p)
    {
        int[] count = new int[p.ticks() + 1];
        generate(p, (t, e, d) -> count[t]++);

        int[] start = new int[p.ticks() + 1];
        int total = 0;
        for (int t = 0; t < p.ticks(); t++)
        {
            start[t] = total;
            total += count[t];
        }
        start[p.ticks()] = total;

        int[] entity = new int[total];
        int[] duration = new int[total];
        int[] cursor = new int[p.ticks()];
        System.arraycopy(start, 0, cursor, 0, p.ticks());
        generate(p, (t, e, d) ->
        {
            int i = cursor[t]++;
            entity[i] = e;
            duration[i] = d;
        });
        return new CastBenchSchedule(p.ticks(), start, entity, duration);
    }

    /** Same seed, same calls, same order — the count pass and the fill pass see identical presses. */
    private static void generate(Params p, Sink sink)
    {
        double meanGap = Math.max(1.0, p.tps() * 60.0 / Math.max(0.01, p.castsPerMinute()));
        int span = Math.max(0, p.maxDuration() - p.minDuration());
        for (int e = 0; e < p.entities(); e++)
        {
            SplittableRandom rng = new SplittableRandom(p.seed() * 0x9E3779B97F4A7C15L + e);
            int t = (int) (rng.nextDouble() * meanGap);
            while (t < p.ticks())
            {
                int dur = p.minDuration() + (span > 0 ? rng.nextInt(span + 1) : 0);
                sink.press(t, e, dur);
                t += dur + 1;
                if (rng.nextDouble() < p.comboChance())
                    t += 1 + rng.nextInt(Math.max(1, p.comboGapMax()));
                else
                    t += (int) (-Math.log(1.0 - rng.nextDouble()) * meanGap);
            }
        }
    }
}
