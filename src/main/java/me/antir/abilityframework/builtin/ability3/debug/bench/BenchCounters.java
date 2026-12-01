package me.antir.abilityframework.builtin.ability3.debug.bench;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * Named event counters for in-game benchmarks. Static and global on purpose (a dev
 * tool, one bench at a time); LongAdder so BenchCount actions stay correct even if a
 * future change runs them off the world thread.
 */
public final class BenchCounters
{
    private static final ConcurrentHashMap<String, LongAdder> COUNTERS = new ConcurrentHashMap<>();

    private BenchCounters() {
    }

    public static void increment(String name)
    {
        COUNTERS.computeIfAbsent(name, key -> new LongAdder()).increment();
    }

    /** Sorted snapshot for reporting; empty map when nothing has counted. */
    public static Map<String, Long> snapshot()
    {
        TreeMap<String, Long> snapshot = new TreeMap<>();
        COUNTERS.forEach((name, adder) -> snapshot.put(name, adder.sum()));
        return snapshot;
    }

    public static void reset()
    {
        COUNTERS.clear();
    }

    public static String format()
    {
        Map<String, Long> snapshot = snapshot();
        if (snapshot.isEmpty()) return "(none)";

        StringBuilder sb = new StringBuilder();
        snapshot.forEach((name, value) -> {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(name).append('=').append(value);
        });
        return sb.toString();
    }
}
