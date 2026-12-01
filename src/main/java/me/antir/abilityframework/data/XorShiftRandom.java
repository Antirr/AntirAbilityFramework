package me.antir.abilityframework.data;

/**
 * Deterministic xorshift64* RNG (design doc 13.4). Seeded per cast so predicting
 * clients and replays roll identically.
 */
public final class XorShiftRandom
{
    private long state = 0x9E3779B97F4A7C15L;

    public void seed(long seed)
    {
        // Avoid the all-zero fixed point.
        state = seed == 0 ? 0x9E3779B97F4A7C15L : seed;
    }

    public long nextLong()
    {
        long x = state;
        x ^= x >>> 12;
        x ^= x << 25;
        x ^= x >>> 27;
        state = x;
        return x * 0x2545F4914F6CDD1DL;
    }

    /** Uniform float in [0, 1). */
    public float nextFloat() {
        return (nextLong() >>> 40) * 0x1.0p-24f;
    }

    /** Uniform int in [0, bound). */
    public int nextInt(int bound) {
        return (int) Math.floorMod(nextLong(), (long) bound);
    }

    /**
     * A stateless uniform float in [0, 1) hashed from (seed, salt) — the stable roll for
     * randomness that must come out IDENTICAL every time the same cast re-runs a list
     * (e.g. a construct OnTick pulsing a FixedRandomRoll volley), where the live cast RNG
     * would re-roll fresh each pulse. Splitmix64 finalizer.
     */
    public static float unitFloat(long seed, long salt)
    {
        long z = seed ^ (salt * 0x9E3779B97F4A7C15L);
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        z ^= z >>> 31;
        return (z >>> 40) * 0x1.0p-24f;
    }
}
