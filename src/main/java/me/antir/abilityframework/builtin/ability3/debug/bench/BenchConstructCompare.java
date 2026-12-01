package me.antir.abilityframework.builtin.ability3.debug.bench;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.task.ParallelRangeTask;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.metrics.metric.HistoricMetric;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.resource.AbilityScheduler;
import me.antir.abilityframework.builtin.ability3.systems.ConstructSystems;
import me.antir.abilityframework.builtin.ability3.systems.construct.behavior.AreaSystem;

import java.util.Map;
import java.util.function.Consumer;

/**
 * The construct-side sequential-vs-parallel A/B test (BenchCompare's sibling): identical
 * seeded scatters of a construct asset (bench_area / bench_orbiter), one phase with
 * Area+Behavior parallel ticking off and one with it on, sampling the engine's
 * per-system metrics (Area + Behavior + drain, so both modes report scan + actions) at
 * the end of each phase plus whole-tick MSPT. Occupancy counters are world-dependent —
 * the player and mobs move through the areas differently each phase — so drift is
 * reported, not failed. One run at a time per world.
 */
public final class BenchConstructCompare
{
    /** Fixed so both phases (and repeat runs) scatter byte-identical layouts. */
    private static final long SEED = 246813579L;
    private static final HytaleLogger logger = HytaleLogger.forEnclosingClass();

    static final class Phase
    {
        double systemAvgMs;
        double systemMaxMs;
        double tickAvgMs;
        double tickMaxMs;
        Map<String, Long> counters;
        int aliveAtSample;
    }

    static final class Run
    {
        Ref<EntityStore> owner;
        String assetId;
        int count;
        int seconds;
        double radius;
        boolean originalAreas;
        Consumer<String> out;
        Phase sequential;
    }

    private BenchConstructCompare() {}

    /** @return an error string, or null when the run started. */
    public static String start(Store<EntityStore> store, Ref<EntityStore> owner, String assetId, int count,
                               int seconds, double radius, Consumer<String> out)
    {
        BenchState state = store.getResource(BenchState.getResourceType());
        if (state.compareRun != null) return "A compare run is already in progress in this world.";

        Run run = new Run();
        run.owner = owner;
        run.assetId = assetId;
        run.count = count;
        run.seconds = Math.max(2, seconds);
        run.radius = radius;
        run.originalAreas = AreaSystem.isParallelTicking();
        run.out = out;
        state.compareRun = run;
        out.accept("Bench construct compare: " + count + "x " + assetId + ", "
            + run.seconds + "s per phase. Phase 1/2: sequential...");
        beginPhase(store, run, false);
        return null;
    }

    private static void beginPhase(ComponentAccessor<EntityStore> accessor, Run run, boolean parallel)
    {
        AreaSystem.setParallelTicking(parallel);
        BenchCounters.reset();
        BenchState state = accessor.getResource(BenchState.getResourceType());
        state.clear(accessor);
        BenchSpawner.spawnConstructs(accessor, run.owner, run.assetId, run.count, run.radius, SEED);

        World world = accessor.getExternalData().getWorld();
        AbilityScheduler scheduler = accessor.getResource(AbilityScheduler.getResourceType());
        scheduler.scheduleIn(world.getTick(), run.seconds * world.getTps(),
            (taskStore, commandBuffer, tick) ->
            {
                try
                {
                    samplePhase(taskStore, commandBuffer, run, parallel);
                }
                catch (Exception e)
                {
                    abort(commandBuffer, run, e);
                }
            });
    }

    /** Never leave a failed run holding the lock or with parallel mode flipped. */
    private static void abort(CommandBuffer<EntityStore> commandBuffer, Run run, Exception cause)
    {
        AreaSystem.setParallelTicking(run.originalAreas);
        BenchState state = commandBuffer.getResource(BenchState.getResourceType());
        state.clear(commandBuffer);
        state.compareRun = null;
        BenchCounters.reset();
        run.out.accept("Bench construct compare aborted: " + cause + " (parallel ticking restored)");
        logger.at(java.util.logging.Level.WARNING).withCause(cause).log("bench construct compare aborted");
    }

    private static void samplePhase(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                    Run run, boolean parallel)
    {
        Phase phase = new Phase();
        addMetric(phase, BenchMetrics.systemMetric(store, AreaSystem.class));
        addMetric(phase, BenchMetrics.systemMetric(store, ConstructSystems.ActionDrainSystem.class));
        World world = store.getExternalData().getWorld();
        HistoricMetric tickMetric = world.getBufferedTickLengthMetricSet();
        phase.tickAvgMs = BenchMetrics.averageMs(tickMetric, BenchMetrics.TICK_PERIOD_10S);
        phase.tickMaxMs = BenchMetrics.maxMs(tickMetric, BenchMetrics.TICK_PERIOD_10S);
        phase.counters = BenchCounters.snapshot();
        phase.aliveAtSample = store.getResource(BenchState.getResourceType()).aliveCount();

        if (!parallel)
        {
            run.sequential = phase;
            run.out.accept("Phase 1 done. Phase 2/2: parallel...");
            beginPhase(commandBuffer, run, true);
        }
        else finish(commandBuffer, run, phase);
    }

    private static void addMetric(Phase phase, HistoricMetric metric)
    {
        if (metric == null) return;
        phase.systemAvgMs += BenchMetrics.averageMs(metric, BenchMetrics.SYSTEM_PERIOD_1S);
        phase.systemMaxMs += BenchMetrics.maxMs(metric, BenchMetrics.SYSTEM_PERIOD_1S);
    }

    private static void finish(CommandBuffer<EntityStore> commandBuffer, Run run, Phase parallel)
    {
        AreaSystem.setParallelTicking(run.originalAreas);
        BenchState state = commandBuffer.getResource(BenchState.getResourceType());
        state.clear(commandBuffer);
        BenchCounters.reset();
        state.compareRun = null;

        Phase sequential = run.sequential;
        Consumer<String> out = run.out;
        out.accept("— Bench construct compare: " + run.count + "x " + run.assetId + " —");
        out.accept("  sequential: " + describe(sequential));
        out.accept("  parallel:   " + describe(parallel) + "  (FJ workers: " + ParallelRangeTask.PARALLELISM + ")");
        if (sequential.counters.equals(parallel.counters)) out.accept("  outcomes identical: YES");
        else out.accept("  outcomes drifted — occupancy depends on who moved through the areas during each phase, "
            + "so small drift is expected. Grossly diverging totals point at the parallel path.");
        if (parallel.systemAvgMs > 0.0001 && sequential.systemAvgMs > 0.0001)
            out.accept(String.format("  construct-system speedup: x%.2f", sequential.systemAvgMs / parallel.systemAvgMs));

        out.accept("  parallel ticking restored (areas " + (run.originalAreas ? "ON" : "OFF") + ")");
    }

    private static String describe(Phase phase)
    {
        return "systems " + BenchMetrics.formatMs(phase.systemAvgMs) + " avg / " + BenchMetrics.formatMs(phase.systemMaxMs)
            + " max | tick " + BenchMetrics.formatMs(phase.tickAvgMs) + " avg / " + BenchMetrics.formatMs(phase.tickMaxMs)
            + " max | alive " + phase.aliveAtSample + " | " + formatCounters(phase.counters);
    }

    private static String formatCounters(Map<String, Long> counters)
    {
        if (counters.isEmpty()) return "(no counters)";

        StringBuilder sb = new StringBuilder();
        counters.forEach((name, value) ->
        {
            if (!sb.isEmpty()) sb.append(", ");
            sb.append(name).append('=').append(value);
        });
        return sb.toString();
    }
}
