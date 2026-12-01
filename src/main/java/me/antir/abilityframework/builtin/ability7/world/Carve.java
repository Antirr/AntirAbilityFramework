package me.antir.abilityframework.builtin.ability7.world;

import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.world.SetBlockSettings;
import com.hypixel.hytale.server.core.universe.world.World;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import me.antir.abilityframework.builtin.ability.data.world.BlockColumn;
import me.antir.abilityframework.builtin.ability.data.world.BlockDamage;
import me.antir.abilityframework.builtin.ability.data.world.BlockLedger;
import me.antir.abilityframework.builtin.ability.data.world.Blocks;
import me.antir.abilityframework.builtin.ability.data.world.Fluids;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * Terrain writes for the block ops: gather positions into a {@link Work}, then break, damage or place
 * them in one chunk-grouped pass. The writers themselves are the framework's ({@link Blocks},
 * {@link BlockDamage}, {@link Fluids}): every write is deferred onto the world thread and grouped per
 * chunk, so a budgeted carve costs a closure per chunk, not per block.
 */
public final class Carve
{
    /** Particles, audio, neighbour reconnection and heightmap off; clients are still told. */
    public static final int QUIET = SetBlockSettings.NO_SEND_PARTICLES
        | SetBlockSettings.NO_SEND_AUDIO
        | SetBlockSettings.NO_UPDATE_NEIGHBOR_CONNECTIONS
        | SetBlockSettings.NO_UPDATE_HEIGHTMAP;

    /** How far a debris sweep may cascade per run. */
    private static final int MAX_DEBRIS = 4096;

    private Carve() {}

    public static int settings(boolean quiet, boolean drops)
    {
        int s = drops ? SetBlockSettings.NONE : SetBlockSettings.NO_DROP_ITEMS;
        return quiet ? s | QUIET : s;
    }

    private static final ThreadLocal<Work> MAIN = ThreadLocal.withInitial(Work::new);
    private static final ThreadLocal<Work> RING = ThreadLocal.withInitial(Work::new);

    /** The thread's main working set, emptied. */
    public static Work main(@Nullable World world) {
        return MAIN.get().reset(world);
    }

    /** A second working set (an explosion's shatter ring beside its hole), emptied. */
    public static Work ring(@Nullable World world) {
        return RING.get().reset(world);
    }

    // ======================== WORK ========================
    /** Positions gathered for one write, with their distance to the op's origin. Per thread, reused. */
    public static final class Work
    {
        @Nullable
        World world;
        long[] packed = new long[256];
        float[] dist2 = new float[256];
        float[] scale = new float[256];
        int count;
        /** Dedupes overlapping figures (scattered cuts). */
        final LongOpenHashSet seen = new LongOpenHashSet();
        final Fluids.Probe probe = new Fluids.Probe();
        final Long2ObjectOpenHashMap<BlockColumn> columns = new Long2ObjectOpenHashMap<>();
        long[] scratch = new long[256];

        Work reset(@Nullable World world)
        {
            this.world = world;
            count = 0;
            seen.clear();
            probe.reset();
            columns.clear();
            return this;
        }

        public int count() {
            return count;
        }

        @Nullable
        BlockColumn column(int x, int z)
        {
            long key = ChunkUtil.indexChunkFromBlock(x, z);
            BlockColumn c = columns.get(key);
            if (c == null && !columns.containsKey(key))
            {
                c = Blocks.columnAt(world, x, z);
                columns.put(key, c);
            }
            return c;
        }

        /** The block id, or {@link Integer#MIN_VALUE} when unloaded. */
        public int idAt(int x, int y, int z)
        {
            BlockColumn c = column(x, z);
            if (c == null || !c.holds(y)) return Integer.MIN_VALUE;
            return c.blockIdOrAir(x, y, z);
        }

        public boolean solid(int x, int y, int z)
        {
            int id = idAt(x, y, z);
            return id != Integer.MIN_VALUE && id != Blocks.air() && !Blocks.clutter(id);
        }

        /** Whether a break should spend budget here: something breakable, or fluid when fluids are taken. */
        public boolean carvable(int x, int y, int z, boolean fluids, boolean protectContainers)
        {
            if (!Blocks.packable(y)) return false;
            BlockColumn c = column(x, z);
            if (c == null || !c.holds(y)) return false;
            if (Blocks.breakable(world, c, x, y, z)) return !protectContainers || !Blocks.hasBlockEntity(c, x, y, z);
            return fluids && probe.present(world, x, y, z);
        }

        /** Adds a position once; false when it was already in. */
        public boolean add(int x, int y, int z, double d2, float scale)
        {
            long p = Blocks.pack(x, y, z);
            if (!seen.add(p)) return false;
            if (count == packed.length)
            {
                int n = count * 2;
                packed = Arrays.copyOf(packed, n);
                dist2 = Arrays.copyOf(dist2, n);
                this.scale = Arrays.copyOf(this.scale, n);
            }
            packed[count] = p;
            dist2[count] = (float) d2;
            this.scale[count] = scale;
            count++;
            return true;
        }

        public boolean contains(int x, int y, int z) {
            return seen.contains(Blocks.pack(x, y, z));
        }

        /** Keeps the {@code budget} nearest the origin (so a capped carve eats outward), then chunk-sorts. */
        void keepNearest(int budget)
        {
            if (budget > 0 && budget < count)
            {
                long[] keys = scratch.length >= count ? scratch : (scratch = new long[count]);
                for (int i = 0; i < count; i++) keys[i] = (long) Float.floatToIntBits(dist2[i]) << 32 | i;
                Arrays.sort(keys, 0, count);
                long[] kept = new long[budget];
                float[] keptScale = new float[budget];
                for (int i = 0; i < budget; i++)
                {
                    int at = (int) keys[i];
                    kept[i] = packed[at];
                    keptScale[i] = scale[at];
                }
                System.arraycopy(kept, 0, packed, 0, budget);
                System.arraycopy(keptScale, 0, scale, 0, budget);
                count = budget;
            }
        }
    }

    // ======================== BREAK ========================
    /**
     * Breaks (or, with {@code damage > 0}, damages) the gathered positions.
     *
     * @param budget        blocks this run may take, nearest the origin first; 0 = all
     * @param damage        engine block health per hit (0..1), scaled per position; 0 destroys outright
     * @param debrisCling   after destroying, also clear blocks left hanging with at most this many solid
     *                      neighbours and nothing under them (cascading); negative = off
     * @return positions written
     */
    public static int breakAll(Work w, int budget, float damage, int settings, boolean fluids, boolean reflow, int debrisCling)
    {
        World world = w.world;
        if (world == null || w.count == 0) return 0;
        w.keepNearest(budget);
        int n = w.count;
        Arrays.sort(w.packed, 0, n);

        int written;
        if (damage > 0f) written = damageScaled(world, w, damage, settings);
        else written = Blocks.clearAll(world, w.packed, n, settings);
        if (fluids) Fluids.clearAll(world, w.packed, n, reflow);
        if (damage <= 0f && debrisCling >= 0) written += debris(w, n, debrisCling, settings);
        return written;
    }

    /**
     * Damage with a per-position scale (falloff already folded in by the gatherer): positions sharing a
     * scale go out together, so a flat hit is one call and a graded ring a handful.
     */
    private static int damageScaled(World world, Work w, float damage, int settings)
    {
        int n = w.count, written = 0;
        // Quantise to tenths: the engine's block health has nowhere near more resolution than that.
        long[] bucket = new long[n];
        for (int band = 10; band >= 1; band--)
        {
            int m = 0;
            float lo = (band - 1) / 10f, hi = band / 10f;
            for (int i = 0; i < n; i++)
            {
                float s = w.scale[i];
                if (s > lo && (s <= hi || band == 10 && s > hi)) bucket[m++] = w.packed[i];
            }
            if (m == 0) continue;
            written += BlockDamage.damageAll(world, bucket, m, settings, damage * hi, 0, 0, 0, 0, BlockDamage.FLAT);
        }
        return written;
    }

    /**
     * Thin random cuts leave single blocks floating; this clears what was left hanging. Writes are
     * deferred, so "already cleared" is tracked here ({@link Work#seen} holds this run's breaks).
     */
    private static int debris(Work w, int broken, int cling, int settings)
    {
        LongOpenHashSet cleared = new LongOpenHashSet(broken);
        for (int i = 0; i < broken; i++) cleared.add(w.packed[i]);
        LongArrayFIFOQueue queue = new LongArrayFIFOQueue(Math.min(MAX_DEBRIS, broken) * 6 + 6);
        for (int i = 0; i < broken; i++) pushNeighbours(queue, w.packed[i]);

        long[] removed = new long[64];
        int count = 0;
        while (!queue.isEmpty() && count < MAX_DEBRIS)
        {
            long p = queue.dequeueLong();
            if (cleared.contains(p)) continue;
            int x = Blocks.unpackX(p), y = Blocks.unpackY(p), z = Blocks.unpackZ(p);
            BlockColumn c = w.column(x, z);
            if (c == null || !c.holds(y) || !Blocks.breakable(w.world, c, x, y, z)) continue;
            if (standing(w, cleared, x, y - 1, z)) continue;
            int held = (standing(w, cleared, x + 1, y, z) ? 1 : 0) + (standing(w, cleared, x - 1, y, z) ? 1 : 0)
                + (standing(w, cleared, x, y, z + 1) ? 1 : 0) + (standing(w, cleared, x, y, z - 1) ? 1 : 0)
                + (standing(w, cleared, x, y + 1, z) ? 1 : 0);
            if (held > cling) continue;
            cleared.add(p);
            if (count == removed.length) removed = Arrays.copyOf(removed, count * 2);
            removed[count++] = p;
            pushNeighbours(queue, p);
        }
        if (count == 0) return 0;
        Arrays.sort(removed, 0, count);
        return Blocks.clearAll(w.world, removed, count, settings);
    }

    private static boolean standing(Work w, LongOpenHashSet cleared, int x, int y, int z) {
        return Blocks.packable(y) && !cleared.contains(Blocks.pack(x, y, z)) && w.solid(x, y, z);
    }

    private static void pushNeighbours(LongArrayFIFOQueue q, long p)
    {
        int x = Blocks.unpackX(p), y = Blocks.unpackY(p), z = Blocks.unpackZ(p);
        q.enqueue(Blocks.pack(x + 1, y, z));
        q.enqueue(Blocks.pack(x - 1, y, z));
        q.enqueue(Blocks.pack(x, y, z + 1));
        q.enqueue(Blocks.pack(x, y, z - 1));
        if (Blocks.packable(y + 1)) q.enqueue(Blocks.pack(x, y + 1, z));
        if (Blocks.packable(y - 1)) q.enqueue(Blocks.pack(x, y - 1, z));
    }

    // ======================== PLACE ========================
    public static final int REPLACE_AIR = 0, REPLACE_ALL = 1, REPLACE_SOLID = 2;

    /** Whether a placement may write here under a replace policy. */
    public static boolean placeable(Work w, int x, int y, int z, int replace, int blockId)
    {
        if (!Blocks.packable(y)) return false;
        BlockColumn c = w.column(x, z);
        if (c == null || !c.holds(y)) return false;
        int id = c.blockIdOrAir(x, y, z);
        if (id == blockId) return false;
        boolean vacant = id == Blocks.air() || Blocks.clutter(id);
        return switch (replace)
        {
            case REPLACE_ALL -> vacant || Blocks.breakable(w.world, c, x, y, z) && !Blocks.hasBlockEntity(c, x, y, z);
            case REPLACE_SOLID -> !vacant && Blocks.breakable(w.world, c, x, y, z) && !Blocks.hasBlockEntity(c, x, y, z);
            default -> vacant;
        };
    }

    /**
     * Writes {@code blockId} at the gathered positions (nearest first under a budget). With a ledger, each
     * position's prior is recorded first, so it can be put back.
     */
    public static int placeAll(Work w, int budget, int blockId, int settings, @Nullable BlockLedger ledger)
    {
        World world = w.world;
        if (world == null || w.count == 0) return 0;
        w.keepNearest(budget);
        int n = w.count;
        long[] positions = new long[n];
        int kept = 0;
        for (int i = 0; i < n; i++)
        {
            long p = w.packed[i];
            if (ledger != null)
            {
                int x = Blocks.unpackX(p), y = Blocks.unpackY(p), z = Blocks.unpackZ(p);
                if (!ledger.capture(world, x, y, z, blockId, true, Fluids.NONE, false, 0)) continue;
            }
            positions[kept++] = p;
        }
        if (kept == 0) return 0;
        int[] ids = new int[kept];
        Arrays.fill(ids, blockId);
        BlockType type = BlockType.getAssetMap().getAsset(blockId);
        BlockType[] types = new BlockType[kept];
        Arrays.fill(types, type);
        return Blocks.writeAll(world, positions, ids, types, kept, settings);
    }
}
