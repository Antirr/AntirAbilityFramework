package me.antir.abilityframework.builtin.ability3.core.shape;

import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The global shape intern + bake caches (design doc 8.6). Hash-consing by canonical
 * value key makes identical shapes {@code ==} across all packs; the radial family
 * shares ONE distance-sorted offset array between every Sphere/SphereShell radius
 * requested anywhere (a ball of radius r is a prefix, a shell is a range).
 */
public final class Shapes
{
    /** Hard cap on block-view radii; r=32 is already ~137k offsets. */
    public static final float MAX_BLOCK_RADIUS = 32.0f;

    private static final ConcurrentHashMap<String, Shape> INTERNED = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, ShapeBlocks> BAKED = new ConcurrentHashMap<>();

    private static final Object RADIAL_LOCK = new Object();
    private static volatile int[] radialPacked = new int[0];
    private static volatile float[] radialDist = new float[0];
    private static float radialMax = -1.0f;

    private Shapes() {}

    /** Structural interning: returns the canonical instance for the shape's key. */
    public static Shape intern(Shape shape) {
        return INTERNED.computeIfAbsent(shape.key(), k -> shape);
    }

    /** Per-key bake cache for shapes that own their offset arrays (box, disc, dome). */
    public static ShapeBlocks bake(String key, java.util.function.Supplier<ShapeBlocks> baker) {
        return BAKED.computeIfAbsent(key, k -> baker.get());
    }

    /**
     * The radial family slice for [rMin, rMax]: every offset with rMin &lt; dist &le; rMax,
     * center-out. rMin &le; 0 yields the full ball prefix.
     */
    public static ShapeBlocks radialSlice(float rMin, float rMax)
    {
        ensureRadial(rMax);
        int[] packed = radialPacked;
        float[] dist = radialDist;
        int start = upperBound(dist, Math.max(0.0f, rMin));
        int end = upperBound(dist, rMax);
        return new ShapeBlocks(packed, start, end);
    }

    /** First index with dist[i] > r. */
    private static int upperBound(float[] dist, float r)
    {
        int lo = 0;
        int hi = dist.length;
        while (lo < hi)
        {
            int mid = (lo + hi) >>> 1;
            if (dist[mid] <= r) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    private static void ensureRadial(float maxRadius)
    {
        if (maxRadius <= radialMax) return;
        synchronized (RADIAL_LOCK)
        {
            if (maxRadius <= radialMax) return;
            float r = Math.min(MAX_BLOCK_RADIUS, maxRadius);
            int ri = (int) Math.ceil(r);
            int estimate = (int) (4.3 * (r + 1) * (r + 1) * (r + 1));
            long[] entries = new long[Math.max(estimate, 64)];
            int count = 0;
            float r2 = r * r;
            for (int x = -ri; x <= ri; x++)
                for (int y = -ri; y <= ri; y++)
                    for (int z = -ri; z <= ri; z++)
                    {
                        float d2 = x * x + y * y + z * z;
                        if (d2 <= r2)
                        {
                            if (count == entries.length)
                                entries = Arrays.copyOf(entries, entries.length * 2);
                            // Sort key: float dist bits in the high word (non-negative
                            // floats order correctly as ints), packed offset low.
                            int distBits = Float.floatToIntBits((float) Math.sqrt(d2));
                            entries[count++] = ((long) distBits << 32) | (ShapeBlocks.pack(x, y, z) & 0xFFFFFFFFL);
                        }
                    }
            Arrays.sort(entries, 0, count);
            int[] packed = new int[count];
            float[] dist = new float[count];
            for (int i = 0; i < count; i++)
            {
                dist[i] = Float.intBitsToFloat((int) (entries[i] >>> 32));
                packed[i] = (int) entries[i];
            }
            radialPacked = packed;
            radialDist = dist;
            radialMax = r;
        }
    }
}
