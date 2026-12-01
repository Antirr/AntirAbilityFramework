package me.antir.abilityframework.builtin.ability.data.world;

import com.hypixel.hytale.server.core.universe.world.World;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Positions claimed by someone, which nothing may break. Complements {@link Blocks#protectList}: the
 * list protects by block type, a claim by who placed it (e.g. a shrine's ordinary-looking walls).
 *
 * <ul>
 * <li>Chunk-bucketed: claimants register chunks, and only a matching chunk asks claimants about the
 *     exact position. An empty registry costs one read on the {@link Blocks#breakable} hot path.</li>
 * <li>Claimants are held weakly, so a structure removed without collapsing loses its claim at the next
 *     GC. Consequently a caller must keep its {@link Claim} strongly reachable (e.g. in a field).</li>
 * <li>Never consulted by {@link BlockPlan}/{@link BlockLedger}, so the claimant can build and restore.</li>
 * <li>Does not stop native explosions (an uncancellable environment break,
 *     {@code BlockHarvestUtils.performBlockBreak}); that needs a block type with no {@code Gathering}.</li>
 * </ul>
 */
public final class BlockClaims
{
    /** Asked only after the chunk bucket matched; see {@link BlockLedger#holds}. */
    @FunctionalInterface
    public interface Claim
    {
        boolean holds(long packed);
    }

    /** (world, chunk) buckets in existence; zero short-circuits every lookup. */
    private static final AtomicInteger LIVE = new AtomicInteger();

    /** Per world: equal packed positions in different worlds are different blocks. */
    private static final Map<World, Index> WORLDS = new ConcurrentHashMap<>();

    private BlockClaims() {}

    /** Idempotent. The claimant decides which positions in the chunk it holds. */
    public static void claimChunk(@Nullable World world, @Nullable Claim claim, long chunkKey)
    {
        if (world == null || claim == null) return;
        WORLDS.computeIfAbsent(world, w -> new Index()).add(chunkKey, claim);
    }

    /** Safe for a claimant that never claimed anything. */
    public static void release(@Nullable World world, @Nullable Claim claim)
    {
        if (world == null || claim == null) return;

        Index index = WORLDS.get(world);
        if (index != null) index.remove(claim);
    }

    /** Drops a claimant from every world, for callers that no longer know which world they claimed in. */
    public static void release(@Nullable Claim claim)
    {
        if (claim == null) return;
        for (Index index : WORLDS.values()) index.remove(claim);
    }

    public static boolean claimed(@Nullable World world, int x, int y, int z)
    {
        if (LIVE.get() == 0 || world == null) return false;
        return claimed(world, Blocks.pack(x, y, z));
    }

    public static boolean claimed(@Nullable World world, long packed)
    {
        if (LIVE.get() == 0 || world == null) return false;

        Index index = WORLDS.get(world);
        return index != null && index.holds(packed);
    }

    /** Forgets every claim in a world being unloaded. */
    public static void forget(@Nullable World world)
    {
        if (world == null) return;

        Index index = WORLDS.remove(world);
        if (index != null) index.drop();
    }

    // ======================== THE PER-WORLD INDEX ========================
    // Copy on write: reads are on sweep inner loops, writes are rare.
    private static final class Index
    {
        /** Never mutated in place: read without a lock, replaced under one. */
        private volatile Long2ObjectMap<WeakReference<Claim>[]> chunks = new Long2ObjectOpenHashMap<>();

        boolean holds(long packed)
        {
            WeakReference<Claim>[] bucket = this.chunks.get(Blocks.chunkKey(packed));
            if (bucket == null) return false;

            for (WeakReference<Claim> ref : bucket)
            {
                Claim claim = ref.get();
                if (claim != null && claim.holds(packed)) return true;
            }
            return false;
        }

        @SuppressWarnings("unchecked")
        synchronized void add(long chunkKey, Claim claim)
        {
            WeakReference<Claim>[] bucket = this.chunks.get(chunkKey);
            if (bucket != null)
            {
                for (WeakReference<Claim> ref : bucket)
                {
                    if (ref.get() == claim) return;
                }
            }

            int width = bucket == null ? 0 : bucket.length;
            WeakReference<Claim>[] grown = (WeakReference<Claim>[]) new WeakReference<?>[width + 1];
            if (width > 0) System.arraycopy(bucket, 0, grown, 0, width);
            grown[width] = new WeakReference<>(claim);

            Long2ObjectOpenHashMap<WeakReference<Claim>[]> copy = new Long2ObjectOpenHashMap<>(this.chunks);
            copy.put(chunkKey, grown);
            this.chunks = copy;

            if (bucket == null) LIVE.incrementAndGet();
        }

        /** Drops a claimant and purges cleared weak references (kept off the read path). */
        @SuppressWarnings("unchecked")
        synchronized void remove(Claim claim)
        {
            Long2ObjectOpenHashMap<WeakReference<Claim>[]> copy = new Long2ObjectOpenHashMap<>();
            int dropped = 0;

            for (Long2ObjectMap.Entry<WeakReference<Claim>[]> entry : this.chunks.long2ObjectEntrySet())
            {
                WeakReference<Claim>[] bucket = entry.getValue();
                int kept = 0;
                WeakReference<Claim>[] survivors = (WeakReference<Claim>[]) new WeakReference<?>[bucket.length];

                for (WeakReference<Claim> ref : bucket)
                {
                    Claim held = ref.get();
                    if (held == null || held == claim) continue;
                    survivors[kept++] = ref;
                }

                if (kept == 0)
                {
                    dropped++;
                    continue;
                }

                copy.put(entry.getLongKey(), kept == bucket.length
                    ? bucket
                    : Arrays.copyOf(survivors, kept));
            }

            this.chunks = copy;
            if (dropped > 0) LIVE.addAndGet(-dropped);
        }

        synchronized void drop()
        {
            int held = this.chunks.size();
            this.chunks = new Long2ObjectOpenHashMap<>();
            if (held > 0) LIVE.addAndGet(-held);
        }
    }
}
