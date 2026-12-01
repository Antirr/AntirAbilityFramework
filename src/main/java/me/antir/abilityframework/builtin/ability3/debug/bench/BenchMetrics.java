package me.antir.abilityframework.builtin.ability3.debug.bench;

import com.hypixel.hytale.component.ComponentRegistry;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.system.ISystem;
import com.hypixel.hytale.metrics.metric.HistoricMetric;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import java.util.function.BiConsumer;

/**
 * Readout helpers over the engine's built-in instrumentation: the store keeps a
 * windowed HistoricMetric (1s/1m/5m) of nanoseconds per ticking system per tick, and
 * each world's TickingThread keeps one (10s/1m/5m) of whole-tick length. We only read.
 */
public final class BenchMetrics
{
    /** Store system metrics period indexes: 0 = 1s window. */
    public static final int SYSTEM_PERIOD_1S = 0;
    /** TickingThread metric period indexes: 0 = 10s window. */
    public static final int TICK_PERIOD_10S = 0;

    private BenchMetrics() {
    }

    /** The tick-time metric of the registered system with this exact class, or null. */
    public static HistoricMetric systemMetric(Store<EntityStore> store, Class<?> systemClass)
    {
        ComponentRegistry.Data<EntityStore> data = store.getRegistry().getData();
        HistoricMetric[] metrics = store.getSystemMetrics();
        int size = Math.min(data.getSystemSize(), metrics.length);
        for (int i = 0; i < size; i++) {
            ISystem<EntityStore> system = data.getSystem(i);
            if (system != null && system.getClass() == systemClass && metrics[i] != null) {
                return metrics[i];
            }
        }
        return null;
    }

    /** Visits every framework ticking system that has recorded samples (simple name, metric). */
    public static void forEachFrameworkSystem(Store<EntityStore> store, BiConsumer<String, HistoricMetric> consumer)
    {
        ComponentRegistry.Data<EntityStore> data = store.getRegistry().getData();
        HistoricMetric[] metrics = store.getSystemMetrics();
        int size = Math.min(data.getSystemSize(), metrics.length);
        for (int i = 0; i < size; i++) {
            ISystem<EntityStore> system = data.getSystem(i);
            if (system == null || metrics[i] == null) {
                continue;
            }
            Class<?> type = system.getClass();
            if (type.getName().startsWith("me.antir.abilityframework")) {
                String name = type.getSimpleName().isEmpty() ? type.getName() : type.getSimpleName();
                consumer.accept(name, metrics[i]);
            }
        }
    }

    public static double averageMs(HistoricMetric metric, int periodIndex) {
        return metric.getAverage(periodIndex) / 1.0e6;
    }

    public static double maxMs(HistoricMetric metric, int periodIndex)
    {
        long max = metric.calculateMax(periodIndex);
        return max == Long.MIN_VALUE ? 0.0 : max / 1.0e6;
    }

    public static String formatMs(double ms) {
        return String.format("%.2fms", ms);
    }
}
