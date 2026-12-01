package me.antir.abilityframework.builtin.ability3.component.construct.behaviors;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;

/**
 * Depletable construct value (design doc 8.1): analytic between touches — nothing
 * accumulates per tick. Piecewise-constant rate bands integrate across boundaries on
 * demand; external modification (and pausing) re-anchors. The ReservoirSystem watches
 * for threshold/empty crossings (constructs number dozens, not ten-thousands).
 */
public class Reservoir implements Component<EntityStore>
{
    public enum OnEmpty
    {
        None,
        Despawn,
        /** Suspends Actions+Motion+Behaviors instead of despawning (a "sputtered" construct). */
        Suspend;

        public static final EnumCodec<OnEmpty> CODEC = new EnumCodec<>(OnEmpty.class);
    }

    /** One value-range rate: applies while value &gt; Above (bands author highest-first). */
    public static class RateBand
    {
        public static final BuilderCodec<RateBand> CODEC = BuilderCodec.builder(RateBand.class, RateBand::new)
            .append(new KeyedCodec<>("Above", Codec.FLOAT), (b, v) -> b.above = v, b -> b.above).add()
            .append(new KeyedCodec<>("RatePerSecond", Codec.FLOAT), (b, v) -> b.ratePerSecond = v, b -> b.ratePerSecond).add()
            .build();

        public float above;
        public float ratePerSecond;
    }

    /** A value crossing hook: actions run when the value passes At in the given direction. */
    public static class Threshold
    {
        public static final BuilderCodec<Threshold> CODEC = BuilderCodec.builder(Threshold.class, Threshold::new)
            .append(new KeyedCodec<>("At", Codec.FLOAT), (t, v) -> t.at = v, t -> t.at).add()
            .append(new KeyedCodec<>("Falling", Codec.BOOLEAN), (t, v) -> t.falling = v, t -> t.falling)
            .documentation("True (default) fires on downward crossings, false on upward.").add()
            .append(new KeyedCodec<>("Do", ActionList.CODEC), (t, v) -> t.actions = v, t -> t.actions).add()
            .build();

        public float at;
        public boolean falling = true;
        public ActionList actions = ActionList.EMPTY;
    }

    public static final BuilderCodec<Reservoir> CODEC = BuilderCodec.builder(Reservoir.class, Reservoir::new)
        .append(new KeyedCodec<>("Value", Codec.FLOAT), (r, v) -> r.anchorValue = v, r -> r.anchorValue).add()
        .append(new KeyedCodec<>("Max", Codec.FLOAT), (r, v) -> r.max = v, r -> r.max).add()
        .append(new KeyedCodec<>("RatePerSecond", Codec.FLOAT), (r, v) -> r.ratePerSecond = v, r -> r.ratePerSecond)
        .documentation("Flat rate; negative drains. Ignored when RateBands is present.").add()
        .append(new KeyedCodec<>("RateBands", new ArrayCodec<>(RateBand.CODEC, RateBand[]::new)), (r, v) -> r.rateBands = v, r -> r.rateBands)
        .documentation("Piecewise rates by value range, authored highest Above first.").add()
        .append(new KeyedCodec<>("OnThreshold", new ArrayCodec<>(Threshold.CODEC, Threshold[]::new)), (r, v) -> r.thresholds = v, r -> r.thresholds).add()
        .append(new KeyedCodec<>("OnEmpty", OnEmpty.CODEC), (r, v) -> r.onEmpty = v, r -> r.onEmpty).add()
        .append(new KeyedCodec<>("Paused", Codec.BOOLEAN), (r, v) -> r.paused = v, r -> r.paused).add()
        .build();

    private float anchorValue = 100.0f;
    private float max = 100.0f;
    private float ratePerSecond;
    /** Runtime multiplier on every rate (freeze = 0.05); re-anchored on change, session-local. */
    private float rateScale = 1.0f;
    private RateBand[] rateBands = new RateBand[0];
    private Threshold[] thresholds = new Threshold[0];
    private OnEmpty onEmpty = OnEmpty.None;
    private boolean paused;
    // Session-local anchor; on load the saved value re-anchors at first touch.
    private transient long anchorTick = Long.MIN_VALUE;
    // Set at spawn by SpawnConstructAction so threshold lists run against the program
    // that compiled them (hot-reload safe). Lost on restart; constructs are session-scoped.
    private transient AbilityProgram program;
    // Last value seen by the ReservoirSystem, for crossing detection.
    private transient float watchedValue = Float.NaN;

    public static ComponentType<EntityStore, Reservoir> getComponentType() {
        return AbilitiesModule.reservoirType();
    }

    /** Programmatic construction for code-spawned constructs (barriers): full at Max. */
    public static Reservoir of(float max, float ratePerSecond, OnEmpty onEmpty)
    {
        Reservoir reservoir = new Reservoir();
        reservoir.anchorValue = max;
        reservoir.max = max;
        reservoir.ratePerSecond = ratePerSecond;
        reservoir.onEmpty = onEmpty;
        return reservoir;
    }

    /** Links + compiles the threshold action lists (called from SpawnConstructAction). */
    public void link(LinkContext ctx)
    {
        for (int i = 0; i < thresholds.length; i++) {
            thresholds[i].actions.link(ctx, "OnThreshold[" + i + "]");
        }
    }

    public void compileChildren(ProgramBuilder builder)
    {
        for (Threshold threshold : thresholds) {
            threshold.actions.compile(builder);
        }
    }

    public float current(long tick, int tps)
    {
        if (anchorTick == Long.MIN_VALUE) {
            anchorTick = tick;
        }
        if (paused) return clamp(anchorValue);

        float elapsed = (tick - anchorTick) / (float) Math.max(1, tps);
        return integrate(anchorValue, elapsed);
    }

    /** Piecewise integration across rate-band boundaries; O(bands), only when read. */
    private float integrate(float start, float elapsed)
    {
        if (rateBands.length == 0) return clamp(start + ratePerSecond * rateScale * elapsed);

        float value = clamp(start);
        float remaining = elapsed;
        for (int guard = 0; guard <= rateBands.length + 1 && remaining > 0.0f; guard++) {
            float rate = rateAt(value) * rateScale;
            if (rate == 0.0f) break;

            float bound = rate < 0.0f ? lowerBound(value) : upperBound(value);
            float toBound = (bound - value) / rate;
            if (toBound >= remaining) {
                value += rate * remaining;
                remaining = 0.0f;
            } else {
                remaining -= Math.max(toBound, 0.0f);
                // Nudge past the boundary so the next band's rate applies.
                value = bound + Math.signum(rate) * 1.0e-4f;
            }
            value = clamp(value);
            if (value <= 0.0f || value >= max) break;
        }
        return clamp(value);
    }

    private float rateAt(float value)
    {
        for (RateBand band : rateBands) {
            if (value > band.above) return band.ratePerSecond;
        }
        return rateBands.length > 0 ? rateBands[rateBands.length - 1].ratePerSecond : ratePerSecond;
    }

    private float lowerBound(float value)
    {
        for (RateBand band : rateBands) {
            if (value > band.above) return Math.max(0.0f, band.above);
        }
        return 0.0f;
    }

    private float upperBound(float value)
    {
        float bound = max;
        for (RateBand band : rateBands) {
            if (value > band.above) return bound;
            bound = band.above;
        }
        return bound;
    }

    /** Re-anchors at an explicit value (external modification, design doc 8.1). */
    public void set(float newValue, long tick)
    {
        anchorValue = clamp(newValue);
        anchorTick = tick;
    }

    public void add(float delta, long tick, int tps)
    {
        set(current(tick, tps) + delta, tick);
    }

    /** Freezes the value where it stands (Suspension RESERVOIR channel). */
    public void pause(long tick, int tps)
    {
        if (!paused) {
            set(current(tick, tps), tick);
            paused = true;
        }
    }

    public void resume(long tick)
    {
        if (paused) {
            paused = false;
            anchorTick = tick;
        }
    }

    public boolean isPaused() {
        return paused;
    }

    /**
     * Scales every rate from now on (1 = normal, 0.05 = trickle, 0 = frozen) — the
     * freeze verb. Re-anchors first so the analytic value stays exact across the change.
     */
    public void setRateScale(float scale, long tick, int tps)
    {
        set(current(tick, tps), tick);
        rateScale = Math.max(0.0f, scale);
    }

    public float rateScale() {
        return rateScale;
    }

    public float max() {
        return max;
    }

    public OnEmpty onEmpty() {
        return onEmpty;
    }

    public float ratePerSecond() {
        return ratePerSecond;
    }

    /** Whether the value can move downward at all (gates the empty watch). */
    public boolean canDrain()
    {
        if (rateBands.length == 0) return ratePerSecond < 0.0f;
        for (RateBand band : rateBands) {
            if (band.ratePerSecond < 0.0f) return true;
        }
        return false;
    }

    public Threshold[] thresholds() {
        return thresholds;
    }

    public AbilityProgram program() {
        return program;
    }

    public void setProgram(AbilityProgram program)
    {
        this.program = program;
    }

    public float watchedValue() {
        return watchedValue;
    }

    public void setWatchedValue(float value)
    {
        watchedValue = value;
    }

    private float clamp(float v) {
        return Math.max(0.0f, Math.min(max, v));
    }

    @Override
    public Component<EntityStore> clone()
    {
        Reservoir copy = new Reservoir();
        copy.anchorValue = anchorValue;
        copy.max = max;
        copy.ratePerSecond = ratePerSecond;
        copy.rateScale = rateScale;
        copy.rateBands = rateBands;
        copy.thresholds = thresholds;
        copy.onEmpty = onEmpty;
        copy.paused = paused;
        copy.anchorTick = anchorTick;
        copy.program = program;
        return copy;
    }
}
