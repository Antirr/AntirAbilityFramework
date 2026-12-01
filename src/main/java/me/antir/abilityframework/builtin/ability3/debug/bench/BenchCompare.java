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
import me.antir.abilityframework.builtin.ability3.systems.construct.projectile.AbilityProjectileSystem;
import me.antir.abilityframework.builtin.ability3.systems.construct.projectile.ProjectileActionDrainSystem;
import me.antir.abilityframework.builtin.ability3.core.program.ConstructProgram;
import me.antir.abilityframework.builtin.ability3.component.resource.AbilityScheduler;

import java.util.Map;
import java.util.function.Consumer;

/**
 * The sequential-vs-parallel A/B test: identical seeded spawns, one phase with parallel
 * ticking off and one with it on, sampling the engine's per-system metrics at the end
 * of each phase (1s window = steady state) plus whole-tick MSPT. Matching lifecycle
 * counters with lower system time is a win; diverging counters point at an ordering
 * bug in the parallel path. Driven entirely by the ability timing wheel on the world
 * thread; one run at a time per world.
 */
public final class BenchCompare
{
    /** Fixed so both phases (and repeat runs) spawn byte-identical volleys. */
    private static final long SEED = 1234567891L;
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
        ConstructProgram def;
        int count;
        int seconds;
        String pattern;
        boolean originalParallel;
        Consumer<String> out;
        Phase sequential;
    }

    private BenchCompare() {}

    /** @return an error string, or null when the run started. */
    public static String start(Store<EntityStore> store, Ref<EntityStore> owner, ConstructProgram def, int count, int seconds,
                               String pattern, Consumer<String> out)
    {
        BenchState state = store.getResource(BenchState.getResourceType());
        if (state.compareRun != null) return "A compare run is already in progress in this world.";

        Run run = new Run();
        run.owner = owner;
        run.def = def;
        run.count = count;
        run.seconds = Math.max(2, seconds);
        run.pattern = pattern;
        run.originalParallel = AbilityProjectileSystem.isParallelTicking();
        run.out = out;
        state.compareRun = run;
        out.accept("Bench compare: " + count + "x " + def.id + " (" + pattern + "), "
            + run.seconds + "s per phase. Phase 1/2: sequential...");
        // From the command this is the Store (outside processing, immediate ops); phase
        // transitions inside the tick pass the wheel task's CommandBuffer instead —
        // store-level mutation from system context throws "Store is currently processing!".
        beginPhase(store, run, false);
        return null;
    }

    private static void beginPhase(ComponentAccessor<EntityStore> accessor, Run run, boolean parallel)
    {
        AbilityProjectileSystem.setParallelTicking(parallel);
        BenchCounters.reset();
        BenchState state = accessor.getResource(BenchState.getResourceType());
        state.clear(accessor);
        BenchSpawner.spawn(accessor, run.owner, run.def, run.count, run.pattern, 0.0f, SEED);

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
        AbilityProjectileSystem.setParallelTicking(run.originalParallel);
        BenchState state = commandBuffer.getResource(BenchState.getResourceType());
        state.clear(commandBuffer);
        state.compareRun = null;
        BenchCounters.reset();
        run.out.accept("Bench compare aborted: " + cause + " (parallel ticking restored to " + (run.originalParallel ? "ON" : "OFF") + ")");
        logger.at(java.util.logging.Level.WARNING).withCause(cause).log("bench compare aborted");
    }

    private static void samplePhase(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                    Run run, boolean parallel)
    {
        Phase phase = new Phase();
        HistoricMetric projectileMetric = BenchMetrics.systemMetric(store, AbilityProjectileSystem.class);
        // Parallel mode runs the lifecycle actions in the drain system; fold it in so
        // both modes report sweep + actions.
        HistoricMetric drainMetric = BenchMetrics.systemMetric(store, ProjectileActionDrainSystem.class);
        if (projectileMetric != null)
        {
            phase.systemAvgMs = BenchMetrics.averageMs(projectileMetric, BenchMetrics.SYSTEM_PERIOD_1S);
            phase.systemMaxMs = BenchMetrics.maxMs(projectileMetric, BenchMetrics.SYSTEM_PERIOD_1S);
        }
        if (drainMetric != null)
        {
            phase.systemAvgMs += BenchMetrics.averageMs(drainMetric, BenchMetrics.SYSTEM_PERIOD_1S);
            phase.systemMaxMs += BenchMetrics.maxMs(drainMetric, BenchMetrics.SYSTEM_PERIOD_1S);
        }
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

    private static void finish(CommandBuffer<EntityStore> commandBuffer, Run run, Phase parallel)
    {
        AbilityProjectileSystem.setParallelTicking(run.originalParallel);
        BenchState state = commandBuffer.getResource(BenchState.getResourceType());
        state.clear(commandBuffer);
        BenchCounters.reset();
        state.compareRun = null;

        Phase sequential = run.sequential;
        Consumer<String> out = run.out;
        out.accept("— Bench compare: " + run.count + "x " + run.def.id + " (" + run.pattern + ") —");
        out.accept("  sequential: " + describe(sequential));
        out.accept("  parallel:   " + describe(parallel) + "  (FJ workers: " + ParallelRangeTask.PARALLELISM + ")");
        boolean identical = sequential.counters.equals(parallel.counters) && sequential.aliveAtSample == parallel.aliveAtSample;
        if (identical) out.accept("  outcomes identical: YES");
        else if (conserved(run, sequential) && conserved(run, parallel))
            // Every projectile is accounted for in both phases; the split between alive
            // and hit just drifted — that's the world changing between phases (chunk
            // load/unload after join is the usual cause), not a parallel-mode bug.
            out.accept("  outcomes drifted but no projectiles lost in either phase — world state changed "
                + "between phases (chunk load/unload). Rerun in a settled world or with pattern 'up'.");
        else out.accept("  INTEGRITY FAILURE: spawned != alive + counted events — investigate parallel mode.");

        if (parallel.systemAvgMs > 0.0001 && sequential.systemAvgMs > 0.0001)
            out.accept(String.format("  projectile-system speedup: x%.2f", sequential.systemAvgMs / parallel.systemAvgMs));

        out.accept("  parallel ticking restored to " + (run.originalParallel ? "ON" : "OFF"));
    }

    /**
     * Bench assets count exactly one lifecycle event per removed projectile (pierce 0,
     * counter-only hooks), so spawned = alive + sum(counters) when nothing was lost.
     */
    private static boolean conserved(Run run, Phase phase)
    {
        long counted = 0;
        for (long value : phase.counters.values())
            counted += value;

        return phase.aliveAtSample + counted == run.count;
    }

    private static String describe(Phase phase)
    {
        return "proj " + BenchMetrics.formatMs(phase.systemAvgMs) + " avg / " + BenchMetrics.formatMs(phase.systemMaxMs)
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
