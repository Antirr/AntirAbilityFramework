package me.antir.abilityframework.castbench;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Resource;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Per-world state of one {@code /castbench} run. World-thread only; the bench systems run
 * sequentially, so the counters are plain fields.
 *
 * <p>A run walks every mode in turn, {@code rounds} times: SPAWN a fresh population shaped for the
 * mode → SETTLE (spawn cost drains out) → RUN the shared schedule (warm-up, then sampled ticks) →
 * despawn → next mode → REPORT.
 */
public class CastBenchState implements Resource<EntityStore>
{
    public enum Phase { IDLE, SPAWN, SETTLE, RUN }

    /** How casters hold their cast. {@code toggle == false}: always present. */
    public record Mode(String name, boolean toggle, int linger) {}

    public record Config(int entities, int ballast, int settleTicks, int warmTicks, int sampleTicks, int rounds,
                         List<Mode> modes, Vector3d spawnAt, Consumer<String> out) {}

    private static final Mode NONE = new Mode("none", false, 0);

    Phase phase = Phase.IDLE;
    Config config;
    CastBenchSchedule schedule;
    @SuppressWarnings("unchecked")
    Ref<EntityStore>[] refs = new Ref[0];

    int now;
    int step;                 // index into the round-robin of modes
    int settleRemaining;
    int runTick;
    int startFrom, startTo;   // schedule slice the start handler applies this tick
    int chainCounter;

    // Counters for the current mode, reset when warm-up ends.
    long casts, adds, reuses, removes, activeSum, presentSum;
    long allocStart;

    // One sample per measured tick.
    long[] driverNs = new long[0], castNs = new long[0], tickNs = new long[0];
    int samples;

    final List<CastBenchReport.Result> results = new ArrayList<>();

    public boolean isIdle() {
        return phase == Phase.IDLE;
    }

    public Phase phase() {
        return phase;
    }

    public Mode mode() {
        return config == null ? NONE : config.modes().get(step % config.modes().size());
    }

    public int totalSteps() {
        return config == null ? 0 : config.modes().size() * config.rounds();
    }

    @SuppressWarnings("unchecked")
    public void begin(Config config, CastBenchSchedule schedule)
    {
        this.config = config;
        this.schedule = schedule;
        this.refs = new Ref[config.entities()];
        this.step = 0;
        this.results.clear();
        this.driverNs = new long[config.sampleTicks()];
        this.castNs = new long[config.sampleTicks()];
        this.tickNs = new long[config.sampleTicks()];
        this.phase = Phase.SPAWN;
    }

    void resetCounters()
    {
        casts = adds = reuses = removes = activeSum = presentSum = 0;
        samples = 0;
    }

    public Consumer<String> out() {
        return config == null ? s -> {} : config.out();
    }

    @Override
    public Resource<EntityStore> clone() {
        return new CastBenchState();
    }
}
