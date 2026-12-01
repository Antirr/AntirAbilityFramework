package me.antir.abilityframework.builtin.ability.data.constructEntity.reservoir;

/**
 * One value-range rate: applies while the reservoir is above {@link #above}.
 *
 * <p>Baked floats, not {@code Value}s: integration runs with no context (including from a codec's save
 * path). Per-entity scaling goes through {@code Reservoir.setRateScale}.
 */
public final class RateBand
{
    public static final RateBand[] EMPTY_ARRAY = new RateBand[0];

    private final float above;
    private final float ratePerSecond;

    public RateBand(float above, float ratePerSecond)
    {
        this.above = above;
        this.ratePerSecond = ratePerSecond;
    }

    /** Strictly greater than. */
    public float above() {
        return this.above;
    }

    /** Negative drains, positive refills. */
    public float ratePerSecond() {
        return this.ratePerSecond;
    }

    @Override
    public String toString() {
        return "RateBand{above " + this.above + " @ " + this.ratePerSecond + "/s}";
    }
}
