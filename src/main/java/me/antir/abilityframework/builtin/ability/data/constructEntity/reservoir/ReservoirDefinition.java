package me.antir.abilityframework.builtin.ability.data.constructEntity.reservoir;

import me.antir.abilityframework.builtin.ability.data.values.Value;

/**
 * One compiled reservoir: a depletable value holding a construct up. An immutable flyweight; per-instance
 * state lives on the entity's {@code Reservoir}.
 *
 * <p>{@code Max} is a {@link Value} resolved in the spawner's context and stamped; the rates are plain
 * floats because integration runs with no context (see {@link RateBand}).
 */
public final class ReservoirDefinition
{
    private final String name;
    private final int id;

    private final Value max;

    /** Flat rate, used when {@link #bands} is empty. Negative drains. */
    private final float ratePerSecond;

    /** Sorted highest {@code Above} first. */
    private final RateBand[] bands;

    private final Threshold[] thresholds;

    /** One of {@code Reservoir.ON_EMPTY_*}. */
    private final byte onEmpty;

    /** Starts stopped, e.g. a dome whose {@code OnBuilt} starts the upkeep clock. */
    private final boolean startPaused;

    public ReservoirDefinition(String name, int id, Value max, float ratePerSecond, RateBand[] bands,
                               Threshold[] thresholds, byte onEmpty, boolean startPaused)
    {
        this.name = name;
        this.id = id;
        this.max = max;
        this.ratePerSecond = ratePerSecond;
        this.bands = bands != null ? bands : RateBand.EMPTY_ARRAY;
        this.thresholds = thresholds != null ? thresholds : Threshold.EMPTY_ARRAY;
        this.onEmpty = onEmpty;
        this.startPaused = startPaused;
    }

    public String name() {
        return this.name;
    }

    public int id() {
        return this.id;
    }

    public Value max() {
        return this.max;
    }

    public float ratePerSecond() {
        return this.ratePerSecond;
    }

    public RateBand[] bands() {
        return this.bands;
    }

    public Threshold[] thresholds() {
        return this.thresholds;
    }

    public byte onEmpty() {
        return this.onEmpty;
    }

    public boolean startPaused() {
        return this.startPaused;
    }

    /** False (no thresholds, no empty policy) lets the watcher skip it entirely. */
    public boolean needsWatching() {
        return this.thresholds.length > 0 || this.onEmpty != 0;
    }

    @Override
    public String toString() {
        return "ReservoirDefinition{" + this.name + ", " + this.bands.length + " bands}";
    }
}
