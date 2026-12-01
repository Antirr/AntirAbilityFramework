package me.antir.abilityframework.builtin.attributes.bench;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentRegistry;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.system.EcsEvent;
import com.hypixel.hytale.component.system.ISystem;
import com.hypixel.hytale.component.system.WorldEventSystem;
import com.hypixel.hytale.component.system.tick.TickingSystem;
import com.hypixel.hytale.metrics.metric.HistoricMetric;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Once-per-tick driver for {@code /attribute bench real}. Advances the per-world state machine:
 * SETTLE (let spawn/component-add cost drain out of the window) → SAMPLE (let the sweep system's
 * 1s metric window fill with steady-state samples) → read the engine's own per-system nanosecond
 * metric, report, and dispatch cleanup.
 *
 * <p>{@link TickingSystem} gets no command buffer, so the despawn is dispatched through a world
 * event whose {@link CleanupSystem} handler does — the same pattern the framework's scheduler uses.
 */
public final class AttributeBenchDriver extends TickingSystem<EntityStore>
{
    /** Period 0 = 1s window for both the system metric and the whole-tick metric. */
    private static final int WINDOW_1S = 0;

    @Override
    public void tick(float dt, int systemIndex, @Nonnull Store<EntityStore> store)
    {
        AttributeBenchState state = store.getResource(AttributeBenchState.getResourceType());
        switch (state.getPhase())
        {
            case SETTLE -> { if (state.tickSettle()) state.toSample(); }
            case SAMPLE -> { if (state.tickSample()) reportAndCleanup(store, state); }
            default     -> { /* IDLE / CLEANUP: nothing */ }
        }
    }

    private void reportAndCleanup(@Nonnull Store<EntityStore> store, @Nonnull AttributeBenchState state)
    {
        Consumer<String> out = state.out();
        int n = state.getEntityCount();
        int k = state.getAttrCount();

        HistoricMetric sweep = systemMetric(store, AttributeBenchSweepSystem.class);
        if (sweep == null)
        {
            out.accept("Bench: sweep system metric not found (was it registered?). Cleaning up.");
        }
        else
        {
            double avgNs = sweep.getAverage(WINDOW_1S);
            long   maxRaw = sweep.calculateMax(WINDOW_1S);
            double maxNs = maxRaw == Long.MIN_VALUE ? 0.0 : maxRaw;
            double perEntityNs = n > 0 ? avgNs / n : 0.0;
            double perOpNs = (n > 0 && k > 0) ? avgNs / ((double) n * k) : 0.0;

            World world = store.getExternalData().getWorld();
            HistoricMetric tickMetric = world.getBufferedTickLengthMetricSet();
            double tickAvgMs = tickMetric.getAverage(WINDOW_1S) / 1.0e6;
            double budgetMs = 1000.0 / world.getTps();

            out.accept(String.format(Locale.ROOT,
                    "— Attribute real-ECS bench: %,d entities x %d attrs (real EntityAttributeMap) —", n, k));
            out.accept(String.format(Locale.ROOT,
                    "sweep system: %.3f ms avg / %.3f ms max per tick  (recalc + drain every attribute, every entity)",
                    avgNs / 1.0e6, maxNs / 1.0e6));
            out.accept(String.format(Locale.ROOT,
                    "per entity: %.1f ns   |   per attribute-op: %.2f ns",
                    perEntityNs, perOpNs));
            out.accept(String.format(Locale.ROOT,
                    "whole tick: %.3f ms avg (real frame impact; budget %.2f ms @ %d tps)",
                    tickAvgMs, budgetMs, world.getTps()));
        }

        state.toCleanup();
        store.invoke(CleanupEvent.INSTANCE);
    }

    /** The engine's auto-recorded tick-time metric for the registered system of this exact class. */
    private static HistoricMetric systemMetric(Store<EntityStore> store, Class<?> systemClass)
    {
        ComponentRegistry.Data<EntityStore> data = store.getRegistry().getData();
        HistoricMetric[] metrics = store.getSystemMetrics();
        int size = Math.min(data.getSystemSize(), metrics.length);
        for (int i = 0; i < size; i++)
        {
            ISystem<EntityStore> system = data.getSystem(i);
            if (system != null && system.getClass() == systemClass && metrics[i] != null) return metrics[i];
        }
        return null;
    }

    /** Stateless marker; the despawn runs in {@link CleanupSystem}, which gets a command buffer. */
    public static final class CleanupEvent extends EcsEvent
    {
        public static final CleanupEvent INSTANCE = new CleanupEvent();
    }

    /** Command-buffer side of cleanup: despawns the bench entities and resets the run to idle. */
    public static final class CleanupSystem extends WorldEventSystem<EntityStore, CleanupEvent>
    {
        public CleanupSystem() { super(CleanupEvent.class); }

        @Override
        public void handle(@Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                           @Nonnull CleanupEvent event)
        {
            AttributeBenchState state = store.getResource(AttributeBenchState.getResourceType());
            int removed = state.clear(commandBuffer);
            state.out().accept("Bench cleanup: despawned " + removed + " entities. Done.");
        }
    }
}
