package me.antir.abilityframework.castbench;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentRegistry;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.system.EcsEvent;
import com.hypixel.hytale.component.system.ISystem;
import com.hypixel.hytale.component.system.WorldEventSystem;
import com.hypixel.hytale.component.system.tick.TickingSystem;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.metrics.metric.HistoricMetric;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.component.Intangible;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.castbench.CastBenchComponents.ActiveCast;
import me.antir.abilityframework.castbench.CastBenchComponents.CastState;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.Locale;
import java.util.UUID;

/**
 * Once-per-tick driver for {@code /castbench}. Spawns each mode's population, replays the shared
 * press schedule through {@link StartSystem} (which gets the command buffer a real input handler
 * would), and samples the engine's own per-system nanosecond metrics.
 *
 * <p>Both the command-buffer flush of the start handler and the flush of the cast tick system run
 * inside their system's timed window, so archetype moves are inside the measured numbers.
 */
public final class CastBenchDriver extends TickingSystem<EntityStore>
{
    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();

    private HistoricMetric driverMetric;
    private HistoricMetric alwaysMetric;
    private HistoricMetric toggleMetric;

    @Override
    public void tick(float dt, int systemIndex, @Nonnull Store<EntityStore> store)
    {
        CastBenchState s = store.getResource(CastBench.stateType());
        s.now++;
        switch (s.phase)
        {
            case SPAWN -> spawn(store, s);
            case SETTLE -> { if (--s.settleRemaining <= 0) startRun(store, s, systemIndex); }
            case RUN -> run(store, s);
            default -> { }
        }
    }

    private static void spawn(Store<EntityStore> store, CastBenchState s)
    {
        CastBenchState.Config cfg = s.config;
        CastBenchState.Mode mode = s.mode();
        Vector3d at = cfg.spawnAt();
        for (int i = 0; i < cfg.entities(); i++)
        {
            Holder<EntityStore> holder = EntityStore.REGISTRY.newHolder();
            holder.addComponent(TransformComponent.getComponentType(), new TransformComponent(new Vector3d(at), new Rotation3f()));
            holder.addComponent(UUIDComponent.getComponentType(), new UUIDComponent(UUID.randomUUID()));
            holder.addComponent(Intangible.getComponentType(), Intangible.INSTANCE);
            holder.addComponent(CastBench.tagType(), new CastBenchComponents.Tag());
            CastBench.addBallast(holder, cfg.ballast());
            if (!mode.toggle()) holder.addComponent(CastBench.castStateType(), new CastState());
            holder.ensureComponent(EntityStore.REGISTRY.getNonSerializedComponentType());
            s.refs[i] = store.addEntity(holder, AddReason.SPAWN);
        }
        s.settleRemaining = Math.max(1, cfg.settleTicks());
        s.phase = CastBenchState.Phase.SETTLE;
        s.out().accept(String.format(Locale.ROOT, "[%d/%d] %s: spawned %,d, settling…",
                s.step + 1, s.totalSteps(), mode.name(), cfg.entities()));
    }

    private void startRun(Store<EntityStore> store, CastBenchState s, int systemIndex)
    {
        HistoricMetric[] metrics = store.getSystemMetrics();
        driverMetric = systemIndex < metrics.length ? metrics[systemIndex] : null;
        alwaysMetric = systemMetric(store, CastBenchSystems.AlwaysTick.class);
        toggleMetric = systemMetric(store, CastBenchSystems.ToggleTick.class);
        s.runTick = 0;
        s.resetCounters();
        s.phase = CastBenchState.Phase.RUN;
    }

    private void run(Store<EntityStore> store, CastBenchState s)
    {
        CastBenchState.Config cfg = s.config;
        int warm = cfg.warmTicks();
        if (s.runTick > warm) sample(store, s);
        if (s.runTick == warm)
        {
            s.resetCounters();
            s.allocStart = allocatedBytes();
        }

        CastBenchSchedule schedule = s.schedule;
        if (s.runTick < schedule.ticks)
        {
            s.startFrom = schedule.tickStart[s.runTick];
            s.startTo = schedule.tickStart[s.runTick + 1];
            if (s.startFrom < s.startTo) store.invoke(StartEvent.INSTANCE);
        }

        s.runTick++;
        if (s.runTick > warm + cfg.sampleTicks()) finishStep(store, s);
    }

    private void sample(Store<EntityStore> store, CastBenchState s)
    {
        int i = s.samples;
        if (i >= s.driverNs.length) return;
        HistoricMetric cast = s.mode().toggle() ? toggleMetric : alwaysMetric;
        s.driverNs[i] = driverMetric == null ? 0 : driverMetric.getLastValue();
        s.castNs[i] = cast == null ? 0 : cast.getLastValue();
        s.tickNs[i] = store.getExternalData().getWorld().getBufferedTickLengthMetricSet().getLastValue();
        s.samples++;
    }

    private static void finishStep(Store<EntityStore> store, CastBenchState s)
    {
        long start = s.allocStart;
        long now = allocatedBytes();
        long alloc = start < 0 || now < 0 ? -1 : now - start;
        int tps = store.getExternalData().getWorld().getTps();

        CastBenchReport.Result result = CastBenchReport.result(s, alloc, tps);
        s.results.add(result);
        s.out().accept(CastBenchReport.line(result));

        despawn(store, s);
        s.step++;
        if (s.step < s.totalSteps())
        {
            s.phase = CastBenchState.Phase.SPAWN;
            return;
        }
        for (String line : CastBenchReport.summary(s)) s.out().accept(line);
        s.phase = CastBenchState.Phase.IDLE;
    }

    /** Despawns every live bench entity. Store-direct is safe here: ticking systems and commands run outside processing. */
    static int despawn(Store<EntityStore> store, CastBenchState s)
    {
        int removed = 0;
        for (int i = 0; i < s.refs.length; i++)
        {
            Ref<EntityStore> ref = s.refs[i];
            s.refs[i] = null;
            if (ref == null || !ref.isValid()) continue;
            store.removeEntity(ref, EntityStore.REGISTRY.newHolder(), RemoveReason.REMOVE);
            removed++;
        }
        return removed;
    }

    /** Bytes allocated so far by the world thread, or -1 when the JVM doesn't track it. */
    private static long allocatedBytes()
    {
        if (THREADS instanceof com.sun.management.ThreadMXBean sun && sun.isThreadAllocatedMemoryEnabled())
            return sun.getCurrentThreadAllocatedBytes();
        return -1;
    }

    private static HistoricMetric systemMetric(Store<EntityStore> store, Class<?> systemClass)
    {
        ComponentRegistry.Data<EntityStore> data = store.getRegistry().getData();
        HistoricMetric[] metrics = store.getSystemMetrics();
        int size = Math.min(data.getSystemSize(), metrics.length);
        for (int i = 0; i < size; i++)
        {
            ISystem<EntityStore> system = data.getSystem(i);
            if (system != null && system.getClass() == systemClass) return metrics[i];
        }
        return null;
    }

    /** Fired by the driver on ticks with presses; the handler applies the current schedule slice. */
    public static final class StartEvent extends EcsEvent
    {
        public static final StartEvent INSTANCE = new StartEvent();
    }

    /** Starts this tick's casts through a command buffer, the way an input handler would. */
    public static final class StartSystem extends WorldEventSystem<EntityStore, StartEvent>
    {
        public StartSystem() { super(StartEvent.class); }

        @Override
        public void handle(@Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                           @Nonnull StartEvent event)
        {
            CastBenchState s = store.getResource(CastBench.stateType());
            CastBenchSchedule schedule = s.schedule;
            boolean toggle = s.mode().toggle();
            for (int i = s.startFrom; i < s.startTo; i++)
            {
                Ref<EntityStore> ref = s.refs[schedule.entity[i]];
                if (ref == null || !ref.isValid()) continue;
                int duration = schedule.duration[i];
                int chain = ++s.chainCounter;
                s.casts++;
                if (!toggle)
                {
                    CastState c = commandBuffer.getComponent(ref, CastBench.castStateType());
                    if (c != null) c.begin(s.now, duration, chain);
                    continue;
                }

                ActiveCast c = commandBuffer.getComponent(ref, CastBench.activeCastType());
                if (c != null)
                {
                    c.begin(s.now, duration, chain);
                    s.reuses++;
                    continue;
                }
                c = new ActiveCast();
                c.begin(s.now, duration, chain);
                commandBuffer.addComponent(ref, CastBench.activeCastType(), c);
                s.adds++;
            }
        }
    }
}
