package me.antir.abilityframework.builtin.ability.data.world;

import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.world.World;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * An explicit list of positions and block ids: a structure shape known only at runtime that can change
 * while standing (e.g. the union of merged domes), which a {@code Figure} formula cannot express. The
 * structure systems still do writing, pacing, ledger and restore.
 *
 * <ul>
 * <li>{@link #transfer} re-plans in place instead of rebuilding: positions in both plans with the same
 *     block are kept, with a different block are queued to conform (paced like a build), and in the old
 *     plan only are queued as orphans (paced like a collapse). The dome never blinks.</li>
 * <li>{@code layer} (role) and {@code author} (contributor) are caller numbering the framework never
 *     reads, so re-plans and repaints can ask what a block was for.</li>
 * </ul>
 */
public final class BlockPlan
{
    private static final long[] NO_LONGS = new long[0];
    private static final int[] NO_INTS = new int[0];
    private static final byte[] NO_BYTES = new byte[0];

    /** A position held but not written. */
    public static final int NOT_PLACED = Integer.MIN_VALUE;

    /**
     * Plan-wide replace and fluid policy ({@code Figure} constants). Defaults: replace all, clear fluids
     * (a dome in a lake would otherwise hold a lake).
     */
    public byte replace = 1;
    public byte fluids = 1;

    /** Packed world positions, in build order. */
    private long[] positions = NO_LONGS;

    private int[] blocks = NO_INTS;

    /** Block assets by id, sparse and shared, so writes never look one up. */
    @Nullable
    private BlockType[] types;

    private byte[] layers = NO_BYTES;

    private byte[] authors = NO_BYTES;

    private int count;

    private Long2IntOpenHashMap index = new Long2IntOpenHashMap();

    /** Positions awaiting a rewrite after the last re-plan (a queue, so the paced drain knows what is left). */
    private long[] conform = NO_LONGS;
    private int conformCount;
    private int conformCursor;

    /** Positions no longer claimed, awaiting hand-back. */
    private long[] orphans = NO_LONGS;
    private int orphanCount;
    private int orphanCursor;

    /**
     * Fixed scatter of entry indices for repeated walks, so a repaint lands as speckle rather than a
     * front rising in build order.
     */
    @Nullable
    private int[] scatter;

    public BlockPlan()
    {
        this.index.defaultReturnValue(-1);
    }

    // ======================== BUILDING ========================
    /** Empties for a fresh bake, keeping the arrays. */
    public void reset(int estimate)
    {
        this.count = 0;
        this.index.clear();
        this.scatter = null;
        if (estimate > this.positions.length) grow(estimate);
    }

    /** A second add at the same position overwrites the first (one entry per position). */
    public void add(long packed, int blockId, byte layer, byte author)
    {
        int existing = this.index.getOrDefault(packed, -1);
        if (existing >= 0)
        {
            this.blocks[existing] = blockId;
            this.layers[existing] = layer;
            this.authors[existing] = author;
            return;
        }

        if (this.count == this.positions.length) grow(Math.max(256, this.count * 2));

        this.positions[this.count] = packed;
        this.blocks[this.count] = blockId;
        this.layers[this.count] = layer;
        this.authors[this.count] = author;
        this.index.put(packed, this.count);
        this.count++;
        this.scatter = null;
    }

    public void add(int x, int y, int z, int blockId, byte layer, byte author) {
        add(Blocks.pack(x, y, z), blockId, layer, author);
    }

    private void grow(int capacity)
    {
        this.positions = Arrays.copyOf(this.positions, capacity);
        this.blocks = Arrays.copyOf(this.blocks, capacity);
        this.layers = Arrays.copyOf(this.layers, capacity);
        this.authors = Arrays.copyOf(this.authors, capacity);
    }

    /** The id to asset table; {@code setBlock} requires a non-null type (see {@code Figure}). */
    public void types(@Nullable BlockType[] byId) {
        this.types = byId;
    }

    @Nullable
    public BlockType typeOf(int blockId)
    {
        BlockType[] table = this.types;
        return table != null && blockId >= 0 && blockId < table.length ? table[blockId] : null;
    }

    // ======================== READING ========================
    public int size() {
        return this.count;
    }

    public boolean isEmpty() {
        return this.count == 0;
    }

    public long positionAt(int entry) {
        return this.positions[entry];
    }

    public int blockAt(int entry) {
        return this.blocks[entry];
    }

    public byte layerAt(int entry) {
        return this.layers[entry];
    }

    public byte authorAt(int entry) {
        return this.authors[entry];
    }

    /** -1 when absent. */
    public int entryAt(long packed) {
        return this.index.getOrDefault(packed, -1);
    }

    public boolean claims(long packed) {
        return this.index.containsKey(packed);
    }

    /** Deterministic shuffle of entry indices (reproducible repaints), built on first use. */
    public int[] scatter()
    {
        int[] order = this.scatter;
        if (order != null && order.length == this.count) return order;

        order = new int[this.count];
        for (int i = 0; i < this.count; i++) order[i] = i;

        // Hash-driven swaps; uniformity does not matter, only spread.
        long h = 0x9E3779B97F4A7C15L;
        for (int i = this.count - 1; i > 0; i--)
        {
            h ^= h >>> 33;
            h *= 0xFF51AFD7ED558CCDL;
            h ^= h >>> 33;
            int j = (int) Math.floorMod(h, i + 1L);
            int swap = order[i];
            order[i] = order[j];
            order[j] = swap;
        }

        this.scatter = order;
        return order;
    }

    /**
     * Builds the plan from a ledger, so a figure-built structure (which has no plan) can be re-planned;
     * this is the "before" for {@link #transfer}. Layer and author come out zero; only which positions
     * were ours matters.
     */
    public void adoptLedgerShape(BlockLedger ledger)
    {
        reset(Math.max(256, ledger.size()));

        for (int row = 0; row < ledger.size(); row++)
        {
            // Guard rows own no block.
            if (ledger.isGuard(row)) continue;

            long packed = ledger.positionAt(row);
            int placed = ledger.placedAt(row);

            // Drains and already-restored rows wrote nothing.
            if (placed == Blocks.stateId(ledger.priorAt(row))) continue;

            add(packed, placed, (byte) 0, (byte) 0);
        }
    }

    // ======================== RE-PLANNING ========================
    /**
     * Lays {@code next} over this plan; afterwards this plan is {@code next}, with
     * {@link #conformPending} and {@link #orphanPending} queues describing the difference, drained
     * paced by the structure systems. The ledger is read, not written, so kept positions keep their
     * prior terrain (lossless).
     *
     * @param ledger null when the structure records nothing
     */
    public void transfer(BlockPlan next, @Nullable BlockLedger ledger)
    {
        this.conformCount = 0;
        this.conformCursor = 0;

        // Undrained orphans survive a re-plan (else they'd be abandoned), except ones reclaimed by next.
        int keptOrphans = 0;
        for (int i = this.orphanCursor; i < this.orphanCount; i++)
        {
            if (next.claims(this.orphans[i])) continue;
            this.orphans[keptOrphans++] = this.orphans[i];
        }
        this.orphanCount = keptOrphans;
        this.orphanCursor = 0;

        // Orphans: held here, not in next, and actually written.
        for (int i = 0; i < this.count; i++)
        {
            long packed = this.positions[i];
            if (next.claims(packed)) continue;

            if (this.blocks[i] != NOT_PLACED) addOrphan(packed);
        }

        // Conform: diffed against the ledger (what is standing), not this plan, since repaints move
        // the visible block without touching the plan.
        for (int j = 0; j < next.count; j++)
        {
            if (next.blocks[j] == NOT_PLACED) continue;

            long packed = next.positions[j];
            int row = ledger != null ? ledger.rowAt(packed) : -1;

            // New to the shape: the drain captures as well as writes.
            if (row < 0)
            {
                addConform(packed);
                continue;
            }

            if (ledger.placedAt(row) != next.blocks[j]) addConform(packed);
        }

        this.positions = next.positions;
        this.blocks = next.blocks;
        this.layers = next.layers;
        this.authors = next.authors;
        this.count = next.count;
        this.index = next.index;
        this.types = next.types != null ? next.types : this.types;
        this.scatter = null;
    }

    private void addConform(long packed)
    {
        if (this.conformCount == this.conform.length)
            this.conform = Arrays.copyOf(this.conform, Math.max(256, this.conformCount * 2));
        this.conform[this.conformCount++] = packed;
    }

    private void addOrphan(long packed)
    {
        if (this.orphanCount == this.orphans.length)
            this.orphans = Arrays.copyOf(this.orphans, Math.max(256, this.orphanCount * 2));
        this.orphans[this.orphanCount++] = packed;
    }

    public int conformPending() {
        return this.conformCount - this.conformCursor;
    }

    public int orphanPending() {
        return this.orphanCount - this.orphanCursor;
    }

    /** -1 when drained. */
    public long nextConform() {
        return this.conformCursor < this.conformCount ? this.conform[this.conformCursor++] : -1L;
    }

    /** -1 when drained. */
    public long nextOrphan() {
        return this.orphanCursor < this.orphanCount ? this.orphans[this.orphanCursor++] : -1L;
    }

    /** Resets spent queues so the arrays do not grow without bound. */
    public void compactQueues()
    {
        if (this.conformCursor >= this.conformCount)
        {
            this.conformCount = 0;
            this.conformCursor = 0;
        }
        if (this.orphanCursor >= this.orphanCount)
        {
            this.orphanCount = 0;
            this.orphanCursor = 0;
        }
    }

    // ======================== REPAINTING ========================
    /**
     * Repaints one entry: the visible block and the ledger's verify id move, the plan entry and prior
     * terrain do not (otherwise the collapse would read the recolour as a player break). No-op when
     * unchanged.
     *
     * @return whether anything was written
     */
    public boolean paint(World world, @Nullable BlockLedger ledger, int entry, int blockId, int settings) {
        return paint(world, ledger, entry, blockId, settings, null);
    }

    /**
     * Repaint queued into a {@link Blocks.Batch} (chunk-grouped, like a build). The chunk is still
     * checked here: {@code setPlaced} must never record a block the world did not receive, and a batch
     * cannot report failure in time. {@code settings} is ignored with a batch (the flush supplies one).
     */
    public boolean paint(World world, @Nullable BlockLedger ledger, int entry, int blockId, int settings,
                         @Nullable Blocks.Batch batch)
    {
        if (entry < 0 || entry >= this.count) return false;
        if (blockId == NOT_PLACED || this.blocks[entry] == NOT_PLACED) return false;

        long packed = this.positions[entry];
        int row = ledger != null ? ledger.rowAt(packed) : -1;

        // The ledger, not the plan, knows what is standing after earlier repaints.
        int standing = row >= 0 ? ledger.placedAt(row) : this.blocks[entry];
        if (standing == blockId) return false;

        int x = Blocks.unpackX(packed);
        int y = Blocks.unpackY(packed);
        int z = Blocks.unpackZ(packed);

        if (batch != null)
        {
            if (Blocks.columnAt(world, x, z) == null) return false;
            batch.add(packed, blockId, typeOf(blockId));
        }
        else if (!Blocks.set(world, x, y, z, blockId, typeOf(blockId), settings)) return false;

        if (row >= 0) ledger.setPlaced(row, blockId);
        return true;
    }
}
