package me.antir.abilityframework.builtin.ability.components.constructEntities;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.data.constructEntity.reservoir.RateBand;
import me.antir.abilityframework.builtin.ability.data.constructEntity.reservoir.ReservoirDefinition;
import me.antir.abilityframework.builtin.ability.data.constructEntity.reservoir.ReservoirDefs;

import javax.annotation.Nullable;

/**
 * A construct's depletable value (fuel, barrier strength): spent by upkeep and by anyone calling
 * {@link #add} with a negative delta.
 *
 * <ul>
 * <li>Analytic: nothing ticks. The value is an anchor plus the rate integrated over elapsed time,
 *     computed on read ({@link #current}); every write re-anchors.</li>
 * <li>Rate bands make the rate a function of the value; authored highest {@code Above} first, each
 *     applies while the value is above its threshold. A flat {@code RatePerSecond} is one band.
 *     {@link #integrate} walks band edges, so the answer is independent of how often it is asked.</li>
 * </ul>
 */
public final class Reservoir implements Component<EntityStore>
{
    /** Nothing happens; whatever cares polls the value. */
    public static final byte ON_EMPTY_NONE = 0;

    /** The construct ends with {@code EndReason.DEPLETED}. */
    public static final byte ON_EMPTY_END = 1;

    /** The construct keeps standing but its pulses are skipped until the value is refilled. */
    public static final byte ON_EMPTY_HOLD = 2;

    public static final BuilderCodec<Reservoir> CODEC = BuilderCodec.builder(Reservoir.class, Reservoir::new)
        .append(new KeyedCodec<>("Def", Codec.STRING), Reservoir::setSavedDef, Reservoir::savedDef)
        .add()
        .append(new KeyedCodec<>("Value", Codec.FLOAT), (r, v) -> r.anchorValue = v, r -> r.anchorValue)
        .add()
        .append(new KeyedCodec<>("Max", Codec.FLOAT), (r, v) -> r.max = v, r -> r.max)
        .add()
        .append(new KeyedCodec<>("Paused", Codec.BOOLEAN), (r, v) -> r.paused = v, r -> r.paused)
        .add()
        .afterDecode(Reservoir::resolveDecoded)
        .build();

    /** Interned through {@link ReservoirDefs#NAMES}. */
    public int def;

    /** The value as of {@link #anchorTick}, not the current value; read {@link #current} instead. */
    private float anchorValue = 100.0f;

    private float max = 100.0f;

    /**
     * When {@link #anchorValue} was true; {@link Long#MIN_VALUE} until first touch. Transient: a
     * restored reservoir re-anchors on the first tick ({@link #restoreAnchor}).
     */
    private transient long anchorTick = Long.MIN_VALUE;

    /** Suspends the rate without changing the value (e.g. a dome still forming). */
    private boolean paused;

    /** Per-entity multiplier on every rate (the rates belong to the shared definition). */
    private transient float rateScale = 1.0f;

    /** Last value the watcher saw, for crossing detection. */
    public transient float watched = Float.NaN;

    /** Set while {@link #ON_EMPTY_HOLD} is in force, so the construct tick can skip its beats. */
    public transient boolean held;

    /** Decode landing for the definition name; ids are session-scoped. */
    @Nullable
    private String savedDef;

    public static ComponentType<EntityStore, Reservoir> getComponentType() {
        return AbilityModule.get().getReservoirComponentType();
    }

    /** Null when the file it came from is gone. */
    @Nullable
    public ReservoirDefinition definition() {
        return ReservoirDefs.byId(this.def);
    }

    // ======================== READING ========================
    /** The anchor integrated forward to {@code tick}. Pure: does not re-anchor. */
    public float current(long tick, int tps)
    {
        if (this.paused || this.anchorTick == Long.MIN_VALUE || tick <= this.anchorTick)
            return clamp(this.anchorValue);

        return integrate(this.anchorValue, (tick - this.anchorTick) / (double) Math.max(1, tps));
    }

    public float max() {
        return this.max;
    }

    /** 0..1 share of {@link #max}. */
    public float fraction(long tick, int tps) {
        return this.max > 0.0f ? current(tick, tps) / this.max : 0.0f;
    }

    public float rateScale() {
        return this.rateScale;
    }

    // ======================== WRITING ========================
    /** Applies a delta to the integrated value and re-anchors. */
    public void add(float delta, long tick, int tps)
    {
        this.anchorValue = clamp(current(tick, tps) + delta);
        this.anchorTick = tick;
    }

    public void set(float value, long tick, int tps)
    {
        this.anchorValue = clamp(value);
        this.anchorTick = tick;
    }

    /** Re-anchors on both edges so paused time is never integrated. */
    public void setPaused(boolean value, long tick, int tps)
    {
        if (value == this.paused) return;
        this.anchorValue = current(tick, tps);
        this.anchorTick = tick;
        this.paused = value;
    }

    /** Re-anchors so the change applies from now, not retroactively. */
    public void setRateScale(float value, long tick, int tps)
    {
        if (value == this.rateScale) return;
        this.anchorValue = current(tick, tps);
        this.anchorTick = tick;
        this.rateScale = Math.max(0.0f, value);
    }

    /** Stamps the ceiling and fills to it. Spawn time only. */
    public void arm(float maxValue, long tick)
    {
        this.max = Math.max(0.0f, maxValue);
        this.anchorValue = this.max;
        this.anchorTick = tick;
        this.watched = this.max;
    }

    /** Must run on the first tick after a load, or the first read integrates from {@link Long#MIN_VALUE}. */
    public void restoreAnchor(long tick)
    {
        if (this.anchorTick == Long.MIN_VALUE)
        {
            this.anchorTick = tick;
            if (Float.isNaN(this.watched)) this.watched = this.anchorValue;
        }
    }

    // ======================== INTEGRATION ========================
    /** Carries {@code value} forward by {@code seconds}, walking band edges rather than time steps. */
    private float integrate(float value, double seconds)
    {
        ReservoirDefinition definition = definition();
        RateBand[] bands = definition != null ? definition.bands() : RateBand.EMPTY_ARRAY;

        double v = value;
        double remaining = seconds;

        // Bounded so a table that fails to make progress cannot hang the world thread.
        for (int step = 0; step < 16 && remaining > 1.0e-9; step++)
        {
            double rate = rateAt(bands, (float) v) * this.rateScale;
            if (rate == 0.0) break;

            // Where the rate changes in the direction of travel, else the tank's own ends.
            double edge = rate < 0.0 ? lowerEdge(bands, (float) v) : upperEdge(bands, (float) v);
            double toEdge = (edge - v) / rate;

            if (toEdge >= remaining || toEdge <= 0.0) return clamp((float) (v + rate * remaining));

            v = edge;
            remaining -= toEdge;

            // Nudge past the edge so the next lookup selects the next band.
            v += rate < 0.0 ? -1.0e-4 : 1.0e-4;
        }

        return clamp((float) v);
    }

    /** The first band the value is above, or the flat rate when there are no bands. */
    private float rateAt(RateBand[] bands, float value)
    {
        ReservoirDefinition definition = definition();
        if (bands.length == 0) return definition != null ? definition.ratePerSecond() : 0.0f;

        for (RateBand band : bands)
        {
            if (value > band.above()) return band.ratePerSecond();
        }
        return 0.0f;
    }

    /** The highest band threshold strictly below the value: where a drain changes rate. */
    private float lowerEdge(RateBand[] bands, float value)
    {
        float edge = 0.0f;
        for (RateBand band : bands)
        {
            if (band.above() < value && band.above() > edge) edge = band.above();
        }
        return edge;
    }

    /** The lowest band threshold at or above the value: where a fill changes rate. */
    private float upperEdge(RateBand[] bands, float value)
    {
        float edge = this.max;
        for (RateBand band : bands)
        {
            if (band.above() >= value && band.above() < edge) edge = band.above();
        }
        return edge;
    }

    private float clamp(float value)
    {
        if (!Float.isFinite(value)) return 0.0f;
        if (value < 0.0f) return 0.0f;
        return Math.min(value, this.max);
    }

    // ======================== PERSISTENCE ========================
    @Nullable
    public String savedDef() {
        return ReservoirDefs.nameOf(this.def);
    }

    public void setSavedDef(@Nullable String value) {
        this.savedDef = value;
    }

    public void resolveDecoded()
    {
        if (this.savedDef != null && !this.savedDef.isEmpty()) this.def = ReservoirDefs.id(this.savedDef);
        this.savedDef = null;
    }

    @Override
    public Component<EntityStore> clone()
    {
        // Prefab copy: no transient history.
        Reservoir copy = new Reservoir();
        copy.def = this.def;
        copy.max = this.max;
        copy.anchorValue = this.anchorValue;
        copy.paused = this.paused;
        return copy;
    }

    /**
     * The save path. The saved value is only fresh because {@code ReservoirSystems.Watch} re-anchors
     * on every pass. Whatever the codec reads, this must carry.
     */
    @Override
    public Component<EntityStore> cloneSerializable()
    {
        Reservoir copy = (Reservoir) clone();
        copy.watched = this.watched;
        return copy;
    }
}
