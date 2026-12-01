package me.antir.abilityframework.builtin.ability.data.world;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.asset.type.fluid.Fluid;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.section.ChunkSection;
import com.hypixel.hytale.server.core.universe.world.chunk.section.FluidSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;

import javax.annotation.Nullable;

/**
 * The one place fluids are read or written. Fluids live in a separate {@link FluidSection} palette
 * (id and 4-bit level per cell) on the section; the block palette there reads {@code Empty}.
 *
 * <p>A real fluid write needs all three, deferred onto the world thread:
 * <ol>
 * <li>{@link FluidSection#setFluid} (the engine's {@code FluidSystems.ReplicateChanges} sends it).</li>
 * <li>{@link ChunkSection#markNeedsSaving()}: {@code setBlock}'s save flag does not cover fluids.</li>
 * <li>{@code setTicking}: the simulation only visits flagged cells, or the fluid freezes.</li>
 * </ol>
 *
 * <p>Reflow (waking neighbours) is optional: a carve wants the lake to close over the hole; a dome
 * drying its interior must not let the sea pour back in.
 */
public final class Fluids
{
    /** Empty cell, unloaded chunk, or no fluid palette. */
    public static final int NONE = 0;

    /** {@code setFluid} masks the level to four bits. */
    private static final int LEVEL_BITS = 4;
    private static final int LEVEL_MASK = (1 << LEVEL_BITS) - 1;

    private Fluids() {}

    // ======================== PACKED STATE ========================
    // Id and level in one int; the level distinguishes a full block from a spill's edge.
    public static int packState(int fluidId, int level) {
        return fluidId <= 0 ? NONE : fluidId << LEVEL_BITS | level & LEVEL_MASK;
    }

    public static int stateFluid(int state) {
        return state >>> LEVEL_BITS;
    }

    public static int stateLevel(int state) {
        return state & LEVEL_MASK;
    }

    @Nullable
    public static Fluid asset(int fluidId)
    {
        return fluidId <= 0 || Fluid.getAssetMap() == null ? null : Fluid.getAssetMap().getAsset(fluidId);
    }

    // ======================== READS ========================
    /**
     * The packed fluid at a position, or {@link #NONE} (also for unloaded chunks: callers only remove or
     * record, and there is nothing either way).
     */
    public static int stateAt(@Nullable World world, int x, int y, int z)
    {
        if (world == null) return NONE;

        Ref<ChunkStore> section = world.getChunkStore().getChunkSectionReferenceAtBlock(x, y, z);
        if (section == null || !section.isValid()) return NONE;

        return stateIn(world.getChunkStore().getStore().getComponent(section, FluidSection.getComponentType()), x, y, z);
    }

    private static int stateIn(@Nullable FluidSection section, int x, int y, int z)
    {
        if (section == null) return NONE;

        int fluidId = section.getFluidId(x, y, z);
        return fluidId <= 0 ? NONE : packState(fluidId, section.getFluidLevel(x, y, z));
    }

    public static boolean present(@Nullable World world, int x, int y, int z) {
        return stateAt(world, x, y, z) != NONE;
    }

    /**
     * A caching reader for sweeps in spatial order: remembers the column and section, so lookups are per
     * section rather than per position. Caller-held and tick-scoped (never static, never kept across an
     * unload).
     */
    public static final class Probe
    {
        private long columnKey = Long.MIN_VALUE;
        @Nullable
        private BlockColumn column;

        private int sectionY = Integer.MIN_VALUE;
        @Nullable
        private FluidSection fluids;

        public void reset()
        {
            this.columnKey = Long.MIN_VALUE;
            this.column = null;
            this.sectionY = Integer.MIN_VALUE;
            this.fluids = null;
        }

        public boolean present(@Nullable World world, int x, int y, int z) {
            return stateAt(world, x, y, z) != NONE;
        }

        public int stateAt(@Nullable World world, int x, int y, int z)
        {
            if (world == null) return NONE;

            long key = ChunkUtil.indexChunkFromBlock(x, z);
            if (key != this.columnKey)
            {
                this.columnKey = key;
                this.sectionY = Integer.MIN_VALUE;
                this.fluids = null;
                this.column = BlockColumn.at(world, x, z);
            }

            if (this.column == null) return NONE;

            int index = ChunkUtil.chunkCoordinate(y);
            if (index != this.sectionY)
            {
                this.sectionY = index;
                this.fluids = this.column.fluids(y);
            }

            return stateIn(this.fluids, x, y, z);
        }
    }

    // ======================== WRITES ========================
    /**
     * Removes the fluid at one position, deferred onto the world thread.
     *
     * @param reflow wake neighbours so surrounding fluid closes over the hole
     * @return whether the write was queued
     */
    public static boolean clear(@Nullable World world, int x, int y, int z, boolean reflow)
    {
        if (world == null) return false;

        BlockColumn column = BlockColumn.at(world, x, z);
        if (column == null) return false;

        world.execute(() ->
        {
            Cursor cursor = new Cursor(column);
            if (cursor.write(x, y, z, NONE)) cursor.nudge(x, y, z, reflow);
        });
        return true;
    }

    /**
     * Removes fluid at every position, one chunk visit per chunk; {@code packed} must be grouped by chunk.
     *
     * @return positions queued
     */
    public static int clearAll(@Nullable World world, long[] packed, int count, boolean reflow)
    {
        if (world == null || packed == null || count <= 0) return 0;

        return runs(world, packed, null, null, count, reflow);
    }

    /**
     * Writes recorded fluids back, one chunk visit per chunk. A {@link #NONE} state clears (dry is also a
     * state to restore). Always reflows, or restored levels leave a seam at the structure's edge.
     *
     * @param verify parallel: the block id the cell must hold (the prior id, since blocks are restored
     *               first); null or {@link Integer#MIN_VALUE} writes unconditionally
     */
    public static int restoreAll(@Nullable World world, long[] positions, int[] states,
                                 @Nullable int[] verify, int count)
    {
        if (world == null || positions == null || states == null || count <= 0) return 0;

        return runs(world, positions, states, verify, count, true);
    }

    /** Splits chunk-grouped positions into one {@link #run} per chunk. */
    private static int runs(World world, long[] positions, @Nullable int[] states, @Nullable int[] verify,
                            int count, boolean reflow)
    {
        int written = 0;
        int start = 0;

        while (start < count)
        {
            long key = Blocks.chunkKey(positions[start]);

            int end = start + 1;
            while (end < count && Blocks.chunkKey(positions[end]) == key) end++;

            written += run(world, positions, states, verify, start, end, reflow);
            start = end;
        }
        return written;
    }

    /** One chunk: one column lookup, one closure. */
    private static int run(World world, long[] positions, @Nullable int[] states,
                           @Nullable int[] verify, int from, int to, boolean reflow)
    {
        int x = Blocks.unpackX(positions[from]);
        int z = Blocks.unpackZ(positions[from]);

        BlockColumn column = BlockColumn.at(world, x, z);
        if (column == null) return 0;

        // Copied: the caller may reuse the scratch arrays.
        long[] runPositions = java.util.Arrays.copyOfRange(positions, from, to);
        int[] runStates = states != null ? java.util.Arrays.copyOfRange(states, from, to) : null;
        int[] runVerify = verify != null ? java.util.Arrays.copyOfRange(verify, from, to) : null;

        world.execute(() ->
        {
            Cursor cursor = new Cursor(column);
            for (int i = 0; i < runPositions.length; i++)
            {
                long position = runPositions[i];
                int px = Blocks.unpackX(position);
                int py = Blocks.unpackY(position);
                int pz = Blocks.unpackZ(position);

                // Verified on the world thread, after the preceding block restore has run.
                if (runVerify != null && runVerify[i] != Integer.MIN_VALUE
                    && !cursor.holds(px, py, pz, runVerify[i])) continue;

                int state = runStates != null ? runStates[i] : NONE;
                if (cursor.write(px, py, pz, state)) cursor.nudge(px, py, pz, reflow);
            }
        });
        return runPositions.length;
    }

    /** World-thread walk over one column's fluid sections, remembering the current section. */
    private static final class Cursor
    {
        private final BlockColumn column;

        private int sectionY = Integer.MIN_VALUE;
        @Nullable
        private FluidSection fluids;
        @Nullable
        private ChunkSection meta;

        Cursor(BlockColumn column)
        {
            this.column = column;
        }

        /** Sets one cell ({@code NONE} clears); marks the section for saving only on an actual change. */
        boolean write(int x, int y, int z, int state)
        {
            if (!at(y)) return false;

            FluidSection section = this.fluids;
            if (section == null) return false;

            int fluidId = stateFluid(state);
            int level = stateLevel(state);
            // Ids are asset indices; a vanished asset restores as nothing, not the wrong liquid.
            if (fluidId > 0 && asset(fluidId) == null) return false;

            if (!section.setFluid(x, y, z, fluidId, (byte) level)) return false;

            if (this.meta != null) this.meta.markNeedsSaving();

            // So a restored fluid settles.
            if (fluidId > 0) Blocks.wake(this.column, x, y, z);
            return true;
        }

        boolean holds(int x, int y, int z, int id) {
            return this.column.blockIdOrAir(x, y, z) == id;
        }

        /** Wakes the six neighbours. */
        void nudge(int x, int y, int z, boolean reflow)
        {
            if (!reflow) return;

            tick(x + 1, y, z);
            tick(x - 1, y, z);
            tick(x, y, z + 1);
            tick(x, y, z - 1);
            tick(x, y + 1, z);
            tick(x, y - 1, z);
        }

        private void tick(int x, int y, int z)
        {
            // Neighbours across a chunk edge need their own column.
            BlockColumn target = this.column.contains(x, z)
                ? this.column : Blocks.columnAt(this.column.world(), x, z);
            Blocks.wake(target, x, y, z);
        }

        private boolean at(int y)
        {
            int index = ChunkUtil.chunkCoordinate(y);
            if (index == this.sectionY) return this.fluids != null;

            this.sectionY = index;
            this.fluids = this.column.fluids(y);
            this.meta = this.fluids != null ? this.column.meta(y) : null;
            return this.fluids != null;
        }
    }
}
