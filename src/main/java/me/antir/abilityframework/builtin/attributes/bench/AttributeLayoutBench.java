package me.antir.abilityframework.builtin.attributes.bench;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Runtime microbenchmark comparing three storage layouts for per-entity attributes under a
 * realistic <em>bulk per-tick</em> workload (regen + two-phase recalc + drain-over-ticks across
 * every entity, every attribute). This is the workload that decides whether moving away from the
 * current array-of-objects layout is worth it.
 *
 * <h3>Layouts</h3>
 * <ul>
 *   <li><b>AoS</b> — array-of-structs, the current design: {@code Entity[] → AttrObj[] → AttrObj}.
 *       Each attribute is its own heap object reached by pointer chase (mirrors
 *       {@code EntityAttributeValue[]}).</li>
 *   <li><b>SoA/entity</b> — the proposal: each entity holds parallel primitive arrays
 *       ({@code double[] base}, {@code double[] current}, …). No per-attribute object.</li>
 *   <li><b>SoA/column</b> — columnar: one flat {@code double[]} per field across <em>all</em>
 *       entities ({@code base[e*K + a]}). Best cache behaviour for cross-entity sweeps and the
 *       layout the engine itself favours for bulk stat work.</li>
 * </ul>
 *
 * <p>The arithmetic is identical across layouts — only indexing/indirection differs — so the
 * delta is purely the cost of the memory layout. Modifiers are stored as primitives in every
 * layout, so this isolates the layout question from the orthogonal "drop the modifier HashMap"
 * optimisation.
 *
 * <p>Timing is min-of-reps after warmup (least-noise estimator); a volatile sink defeats
 * dead-code elimination. Runs inline on the caller's thread — a large run briefly stalls that
 * thread (no entities are touched; it is pure CPU).
 */
public final class AttributeLayoutBench
{
    /** Blackhole — prevents the JIT from eliminating the workload. */
    public static volatile double SINK;

    private static final double DRAIN  = 0.5;  // per-tick drain (ability cost over ticks)
    private static final double REGEN  = 0.7;  // per-tick regen (net positive so values ride the cap, not pinned at 0)
    private static final int    WARMUP_TICKS = 200;
    private static final int    REPS = 8;

    private AttributeLayoutBench() {}

    // ── AoS: array-of-structs (current design) ────────────────────────────────
    private static final class AoSAttr
    {
        double base;
        double current;
        double[] modAdd;   // additive modifiers
        double   modMul;   // combined multiplicative factor
    }

    // ── Result of one layout's run ────────────────────────────────────────────
    private record LayoutResult(String name, double nsPerOp, double minMsPerTick, long bytes) {}

    public static List<String> run(int entities, int attrs, int mods, int ticks, int scatterBytes)
    {
        entities = Math.max(1, entities);
        attrs    = Math.max(1, attrs);
        mods     = Math.max(0, mods);
        ticks    = Math.max(1, ticks);
        scatterBytes = Math.max(0, scatterBytes);

        final int N = entities, K = attrs, M = mods;
        final long opsPerTick = (long) N * K;

        // Each layout is built, measured, and released in isolation (only one structure resident
        // at a time). Keeping all three live at once lets their arrays thrash each other's cache
        // and TLB, which made large-working-set runs swing wildly between launches.
        LayoutResult aosR = measureAoS(N, K, M, scatterBytes, ticks, opsPerTick);
        LayoutResult peR  = measurePerEntity(N, K, M, ticks, opsPerTick);
        LayoutResult colR = measureColumnar(N, K, M, ticks, opsPerTick);

        return report(N, K, M, ticks, scatterBytes, aosR, peR, colR);
    }

    private static LayoutResult measureAoS(int N, int K, int M, int scatterBytes, int ticks, long opsPerTick)
    {
        AoSAttr[][] aos = new AoSAttr[N][K];
        List<Object> scatterKeepAlive = scatterBytes > 0 ? new ArrayList<>(N * K) : null;
        for (int e = 0; e < N; e++)
        {
            for (int a = 0; a < K; a++)
            {
                AoSAttr at = new AoSAttr();
                at.base = 100.0 + a;
                at.current = at.base;
                at.modAdd = new double[M];
                for (int m = 0; m < M; m++) at.modAdd[m] = (m + 1) * 0.5;
                at.modMul = 1.0 + 0.1 * ((a % 3));
                aos[e][a] = at;
                if (scatterBytes > 0) scatterKeepAlive.add(new byte[scatterBytes]);
            }
        }
        LayoutResult r = measure("AoS (objects, today)", ticks, opsPerTick, () -> tickAoS(aos, N, K, M));
        if (scatterKeepAlive != null) SINK += scatterKeepAlive.size(); // keep alive past timing
        return new LayoutResult(r.name, r.nsPerOp, r.minMsPerTick, estimateAoS(N, K, M, scatterBytes));
    }

    private static LayoutResult measurePerEntity(int N, int K, int M, int ticks, long opsPerTick)
    {
        double[][] base = new double[N][K];
        double[][] cur  = new double[N][K];
        double[][] add  = new double[N][K * M];
        double[][] mul  = new double[N][K];
        for (int e = 0; e < N; e++)
        {
            for (int a = 0; a < K; a++)
            {
                base[e][a] = 100.0 + a;
                cur[e][a]  = base[e][a];
                for (int m = 0; m < M; m++) add[e][a * M + m] = (m + 1) * 0.5;
                mul[e][a]  = 1.0 + 0.1 * ((a % 3));
            }
        }
        LayoutResult r = measure("SoA / entity", ticks, opsPerTick, () -> tickPerEntity(base, cur, add, mul, N, K, M));
        return new LayoutResult(r.name, r.nsPerOp, r.minMsPerTick, estimatePerEntity(N, K, M));
    }

    private static LayoutResult measureColumnar(int N, int K, int M, int ticks, long opsPerTick)
    {
        double[] base = new double[N * K];
        double[] cur  = new double[N * K];
        double[] add  = new double[N * K * M];
        double[] mul  = new double[N * K];
        for (int e = 0; e < N; e++)
        {
            for (int a = 0; a < K; a++)
            {
                int idx = e * K + a;
                base[idx] = 100.0 + a;
                cur[idx]  = base[idx];
                for (int m = 0; m < M; m++) add[idx * M + m] = (m + 1) * 0.5;
                mul[idx]  = 1.0 + 0.1 * ((a % 3));
            }
        }
        LayoutResult r = measure("SoA / column", ticks, opsPerTick, () -> tickColumnar(base, cur, add, mul, N, K, M));
        return new LayoutResult(r.name, r.nsPerOp, r.minMsPerTick, estimateColumnar(N, K, M));
    }

    // ── Per-tick workloads (identical math, different layout) ──────────────────
    private static double tickAoS(AoSAttr[][] aos, int N, int K, int M)
    {
        double sink = 0;
        for (int e = 0; e < N; e++)
        {
            AoSAttr[] row = aos[e];
            for (int a = 0; a < K; a++)
            {
                AoSAttr at = row[a];
                double eff = at.base;
                double[] add = at.modAdd;
                for (int m = 0; m < M; m++) eff += add[m];
                double max = eff * at.modMul;
                double cur = Math.max(0.0, Math.min(at.current - DRAIN + REGEN, max));
                at.current = cur;
                sink += cur;
            }
        }
        return sink;
    }

    private static double tickPerEntity(double[][] base, double[][] cur, double[][] add, double[][] mul, int N, int K, int M)
    {
        double sink = 0;
        for (int e = 0; e < N; e++)
        {
            double[] b = base[e], c = cur[e], ad = add[e], mu = mul[e];
            for (int a = 0; a < K; a++)
            {
                double eff = b[a];
                int off = a * M;
                for (int m = 0; m < M; m++) eff += ad[off + m];
                double max = eff * mu[a];
                double v = Math.max(0.0, Math.min(c[a] - DRAIN + REGEN, max));
                c[a] = v;
                sink += v;
            }
        }
        return sink;
    }

    private static double tickColumnar(double[] base, double[] cur, double[] add, double[] mul, int N, int K, int M)
    {
        double sink = 0;
        int total = N * K;
        for (int idx = 0; idx < total; idx++)
        {
            double eff = base[idx];
            int off = idx * M;
            for (int m = 0; m < M; m++) eff += add[off + m];
            double max = eff * mul[idx];
            double v = Math.max(0.0, Math.min(cur[idx] - DRAIN + REGEN, max));
            cur[idx] = v;
            sink += v;
        }
        return sink;
    }

    // ── Timing harness ────────────────────────────────────────────────────────
    @FunctionalInterface private interface Pass { double run(); }

    private static LayoutResult measure(String name, int ticks, long opsPerTick, Pass pass)
    {
        double sink = 0;
        for (int t = 0; t < WARMUP_TICKS; t++) sink += pass.run();

        // Settle: drain pending GC from structure-building so it can't fire mid-measurement.
        settle();

        long best = Long.MAX_VALUE;
        for (int r = 0; r < REPS; r++)
        {
            long t0 = System.nanoTime();
            for (int t = 0; t < ticks; t++) sink += pass.run();
            long dt = System.nanoTime() - t0;
            if (dt < best) best = dt;
        }
        SINK += sink;

        double nsPerOp = (double) best / ((double) ticks * opsPerTick);
        double minMsPerTick = (best / (double) ticks) / 1_000_000.0;
        return new LayoutResult(name, nsPerOp, minMsPerTick, 0);
    }

    @SuppressWarnings("CallToSystemGC")
    private static void settle()
    {
        for (int i = 0; i < 3; i++)
        {
            System.gc();
            try { Thread.sleep(20); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
        }
    }

    // ── Heap-footprint estimates (compressed oops, 8-byte align; approximate) ──
    private static long alignUp(long n) { return (n + 7L) & ~7L; }
    private static long arrayBytes(long elems, long elemSize) { return alignUp(16 + elems * elemSize); }

    private static long estimateAoS(int N, int K, int M, int scatter)
    {
        long entitiesArr = arrayBytes(N, 8);                 // AoSAttr[][] outer refs
        long perAttrObj  = alignUp(16 + 8 + 8 + 8 + 8);      // header + base + current + modMul + ref
        long modArr      = arrayBytes(M, 8);
        long innerArr    = arrayBytes(K, 8);                 // AoSAttr[] per entity
        long scatterObj  = scatter > 0 ? arrayBytes(scatter, 1) : 0;
        return entitiesArr + (long) N * innerArr + (long) N * K * (perAttrObj + modArr + scatterObj);
    }

    private static long estimatePerEntity(int N, int K, int M)
    {
        long entitiesArr = arrayBytes(N, 8);                 // double[][] outer refs (×4 arrays)
        long perEntity   = arrayBytes(K, 8) * 3 + arrayBytes((long) K * M, 8); // base+cur+mul + add
        return entitiesArr * 4 + (long) N * perEntity;
    }

    private static long estimateColumnar(int N, int K, int M)
    {
        long cells = (long) N * K;
        return arrayBytes(cells, 8) * 3 + arrayBytes(cells * M, 8); // base + cur + mul + add
    }

    // ── Report ────────────────────────────────────────────────────────────────
    private static List<String> report(int N, int K, int M, int ticks, int scatter,
                                        LayoutResult aos, LayoutResult pe, LayoutResult col)
    {
        List<String> out = new ArrayList<>();
        out.add(String.format(Locale.ROOT,
                "— Attribute layout bench: %,d entities x %d attrs x %d mods, %d ticks/rep%s —",
                N, K, M, ticks, scatter > 0 ? (", scatter " + scatter + "B") : ""));
        out.add(String.format(Locale.ROOT, "%-22s %10s %12s %12s %10s", "layout", "ns/op", "ms/tick", "heap", "speedup"));
        out.add(line(aos, aos));
        out.add(line(pe,  aos));
        out.add(line(col, aos));
        out.add(String.format(Locale.ROOT,
                "ops/tick = %,d (entities x attrs). speedup vs AoS = lower ns/op. Pure-CPU; no entities touched.",
                (long) N * K));
        // The AoS pointer-chase penalty only appears once the live data outgrows CPU cache.
        long workingSet = aos.bytes;
        out.add(workingSet < (8L << 20)
                ? "NOTE: working set fits in CPU cache here — layouts tie; the AoS penalty only shows at larger entity counts."
                : "NOTE: working set exceeds typical CPU cache — this is where AoS pointer-chasing costs vs SoA; 500k+ also turns bandwidth/GC-bound and noisier.");
        return out;
    }

    private static String line(LayoutResult r, LayoutResult base)
    {
        double speedup = base.nsPerOp / r.nsPerOp;
        return String.format(Locale.ROOT, "%-22s %10.2f %12.3f %12s %9.2fx",
                r.name, r.nsPerOp, r.minMsPerTick, humanBytes(r.bytes), speedup);
    }

    private static String humanBytes(long b)
    {
        if (b >= 1L << 30) return String.format(Locale.ROOT, "%.2f GB", b / (double) (1L << 30));
        if (b >= 1L << 20) return String.format(Locale.ROOT, "%.1f MB", b / (double) (1L << 20));
        if (b >= 1L << 10) return String.format(Locale.ROOT, "%.1f KB", b / (double) (1L << 10));
        return b + " B";
    }
}
