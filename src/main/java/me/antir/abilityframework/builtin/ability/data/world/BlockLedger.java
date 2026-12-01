package me.antir.abilityframework.builtin.ability.data.world;

import com.hypixel.hytale.server.core.universe.world.World;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * What was at each position before a structure (or explosion) wrote over it, so it can be put back.
 *
 * <ul>
 * <li>{@link #positions} ({@link Blocks#pack}, chunk in the high bits, so a numeric sort groups by
 *     chunk) with {@link #rows} parallel: prior state and the id written. Air gets a row too, since the
 *     written id is what restore verifies against.</li>
 * <li>Restore only gives a position back if it still holds what was written, so player edits since
 *     are left alone with no break watching needed. Verified per position (shell, floor and interior
 *     write different ids).</li>
 * <li>Fluids ({@link Fluids}) are a separate palette, tracked in {@link #fluidRows} only once something
 *     drains; a slot of zero means "not taken by this ledger", so restore never drains fluid that
 *     arrived later.</li>
 * <li>A ledger is also a {@link BlockClaims.Claim}: {@link #claimInto} makes every held position
 *     unbreakable until released. Off unless the owner asks (an explosion's crater must stay
 *     mineable).</li>
 * </ul>
 */
public final class BlockLedger implements BlockClaims.Claim
{
    private static final long[] NO_LONGS = new long[0];

    /** A fluid slot this ledger never took (slots are prior fluid + 1). */
    private static final int FLUID_UNOWNED = 0;

    /** Row layout: prior state ({@link Blocks#packState}) in the low 44 bits, written id above. */
    private static final int PLACED_SHIFT = 44;
    private static final long PRIOR_MASK = (1L << PLACED_SHIFT) - 1L;

    /**
     * Placed id of a guard row, which wrote nothing and only watches a position. A covering write also
     * guards the cell beneath it, because the engine's {@code SpreadTo} turns covered grass to dirt; at
     * restore the guard becomes {@link Blocks#VERIFY_CHANGED} and repairs only changed cells.
     *
     * <p>Guard rows are invisible to "did we write here" ({@link #wrote}, {@link #rowAt}), or
     * {@code Overlap: "Skip"} floors and Dismantle would treat terrain as the structure's own.
     */
    public static final int GUARD = (1 << (64 - PLACED_SHIFT)) - 1;

    /** Sorted at {@link #seal}. */
    private long[] positions = NO_LONGS;

    private long[] rows = NO_LONGS;

    /** Prior fluid + 1, parallel to {@link #positions}; null until the first drain, then full capacity. */
    @Nullable
    private int[] fluidRows;

    /**
     * Row layers, parallel to {@link #positions}; null while everything is layer zero. Layers let one
     * position carry several rows (terrain to floor in layer 0, floor to shrine in layer 1), so lifting
     * the shrine alone reveals the floor.
     */
    @Nullable
    private byte[] layers;

    /** So the used set fits one int. */
    public static final int MAX_LAYERS = 32;

    /** Bit per layer with at least one row. */
    private int layerMask = 1;

    private int count;

    /** Paced restore progress; an index into {@link #order} when there is one. */
    private int cursor;

    /**
     * When each row is restored, or null for stored (chunk) order. Chunk order would collapse a dome one
     * column at a time; each slice of this order is re-sorted to chunk order before writing. See
     * {@link #restoreOrder} and {@link #slice}. Transient; null falls back to stored order.
     */
    @Nullable
    private transient int[] order;

    /** The rank last asked for, so a layered ledger can rebuild {@link #order}. */
    @Nullable
    private transient Rank rank;

    /** Rank field half-width in {@link #restoreOrder}, and the clamp on a rank (prevents overflow). */
    private static final int RANK_BIAS = 1 << 20;

    private boolean sealed;

    /** Position to row index per layer, so rewrites update. Dropped at {@link #seal} unless retained. */
    private Long2IntOpenHashMap[] index = newIndex(1);

    /** Generation boundaries as offsets into {@link #order}; null when single layer. See {@link #ensureOrder}. */
    @Nullable
    private transient int[] generations;

    /** Whether the lookup survives {@link #seal}; re-armed by the owner after load. */
    private transient boolean retainIndex;

    // ======================== THE CLAIM ========================
    // Off by default: the owner decides (Structure, from the definition's Claim key).
    @Nullable
    private transient World claimWorld;

    /** Chunk keys are never negative. */
    private static final long NO_CHUNK = -1L;

    /** Memo so a chunk-coherent build registers once per chunk rather than per block. */
    private transient long lastClaimChunk = NO_CHUNK;

    /**
     * Rows from the front in sorted order, which {@link #holds} may binary search. After {@link #seal},
     * later writes only append, so a sorted prefix remains and the tail is covered by the live lookup.
     */
    private transient int sortedTo;

    /**
     * Starts (or with null, stops) defending everything held. Idempotent per world, so owners may call
     * it every tick; that is also how a structure re-claims after a restart.
     */
    public void claimInto(@Nullable World world)
    {
        if (this.claimWorld == world) return;

        if (this.claimWorld != null) BlockClaims.release(this.claimWorld, this);
        this.claimWorld = world;
        this.lastClaimChunk = NO_CHUNK;
        if (world == null) return;

        // Existing rows (the whole dome for a ledger loaded from disk).
        for (int row = 0; row < this.count; row++) claimChunkOf(this.positions[row]);
    }

    public void unclaim() {
        claimInto(null);
    }

    /**
     * Whether this ledger still holds a position: binary search over the sorted prefix (no index needed
     * after seal), then the live lookup for unsorted rows. Any layer counts; rows already restored or
     * forgotten do not ({@link #claims}), so a collapse releases positions as it goes.
     */
    @Override
    public boolean holds(long packed)
    {
        if (this.count == 0) return false;

        int end = Math.min(this.sortedTo, this.count);
        if (end > 0)
        {
            int found = Arrays.binarySearch(this.positions, 0, end, packed);
            if (found >= 0)
            {
                // Equal positions (different layers) are adjacent; walk from the run's start.
                int from = found;
                while (from > 0 && this.positions[from - 1] == packed) from--;

                for (int row = from; row < end && this.positions[row] == packed; row++)
                {
                    if (claims(row)) return true;
                }
            }
        }

        // Unsorted rows: exactly the cases where the lookup is alive.
        return !this.sealed && wrote(packed);
    }

    private void claimChunkOf(long packed)
    {
        if (this.claimWorld == null) return;

        long key = Blocks.chunkKey(packed);
        if (key == this.lastClaimChunk) return;

        BlockClaims.claimChunk(this.claimWorld, this, key);
        this.lastClaimChunk = key;
    }

    /** One map per layer: a packed position has no spare bits for a layer. */
    private static Long2IntOpenHashMap[] newIndex(int layers)
    {
        Long2IntOpenHashMap[] made = new Long2IntOpenHashMap[layers];
        made[0] = new Long2IntOpenHashMap();
        made[0].defaultReturnValue(-1);
        return made;
    }

    private Long2IntOpenHashMap indexFor(int layer)
    {
        if (layer < 0 || layer >= MAX_LAYERS) layer = 0;
        if (layer >= this.index.length) this.index = Arrays.copyOf(this.index, layer + 1);

        Long2IntOpenHashMap map = this.index[layer];
        if (map == null)
        {
            map = new Long2IntOpenHashMap();
            map.defaultReturnValue(-1);
            this.index[layer] = map;
        }
        return map;
    }

    @Nullable
    private Long2IntOpenHashMap peekIndex(int layer) {
        return layer >= 0 && layer < this.index.length ? this.index[layer] : null;
    }

    /** Only a layered ledger needs a generation walk. */
    private boolean layered() {
        return Integer.bitCount(this.layerMask) > 1;
    }

    public int layerAt(int row)
    {
        byte[] rowLayers = this.layers;
        return rowLayers != null && row >= 0 && row < this.count ? rowLayers[row] : 0;
    }

    private void setLayer(int row, int layer)
    {
        if (layer == 0 && this.layers == null) return;

        if (this.layers == null)
        {
            // Position-array capacity, so it stays parallel through grows.
            if (this.positions.length == 0) return;
            this.layers = new byte[this.positions.length];
        }
        this.layers[row] = (byte) layer;
        this.layerMask |= 1 << layer;
    }

    public int size() {
        return this.count;
    }

    public boolean isEmpty() {
        return this.count == 0;
    }

    /** Rows to persist to survive a restart. */
    public int rows() {
        return this.count;
    }

    public boolean isSpent() {
        return this.cursor >= this.count;
    }

    /**
     * Whether this ledger has written a position. Only meaningful while building: the lookup is dropped
     * at {@link #seal} (unless retained), after which this answers false.
     */
    public boolean wrote(long packed)
    {
        for (Long2IntOpenHashMap map : this.index)
        {
            if (map != null && claims(map.getOrDefault(packed, -1))) return true;
        }
        return false;
    }

    /**
     * Whether a row is a block this ledger put down. Guards, drains (which record the standing id as
     * placed) and restored or forgotten rows all read as "placed what was already here" and do not count.
     */
    private boolean claims(int row)
    {
        if (row < 0 || row >= this.count) return false;
        int placed = (int) (this.rows[row] >>> PLACED_SHIFT);
        return placed != GUARD && placed != Blocks.stateId(this.rows[row] & PRIOR_MASK);
    }

    /** Restore verify: the written id, or {@link Blocks#VERIFY_CHANGED} for a guard row. */
    private static int verifyFor(long row)
    {
        int placed = (int) (row >>> PLACED_SHIFT);
        return placed == GUARD ? Blocks.VERIFY_CHANGED : placed;
    }

    public boolean isGuard(int row) {
        return row >= 0 && row < this.count && (int) (this.rows[row] >>> PLACED_SHIFT) == GUARD;
    }

    /** For a layer-scoped {@code Skip}. */
    public boolean wrote(long packed, int layer)
    {
        return claims(guardRowAt(packed, layer));
    }

    /** @param mask bit per layer */
    public boolean wroteAny(long packed, int mask)
    {
        int live = mask & this.layerMask;
        while (live != 0)
        {
            int layer = Integer.numberOfTrailingZeros(live);
            live &= live - 1;
            if (wrote(packed, layer)) return true;
        }
        return false;
    }

    /**
     * Records what is at a position and what will replace it, and says whether the write may proceed
     * (one call, so a caller cannot write without recording).
     *
     * @param protectEntities refuse positions with a block component entity (contents cannot be restored)
     * @param fluidState      {@link Fluids#stateAt} here, usually from the caller's cached probe
     * @param takesFluid      whether the caller will actually drain it; false leaves the slot unowned so
     *                        restore never drains fluid that arrived on its own
     * @param layer           0..{@link #MAX_LAYERS}-1; anything else is layer zero. Each layer looks only
     *                        in its own lookup, so the first holds the terrain and later ones the block below
     */
    public boolean capture(World world, int x, int y, int z, int placedId, boolean protectEntities,
                           int fluidState, boolean takesFluid, int layer)
    {
        long here = Blocks.stateAt(world, x, y, z);
        if (here == Blocks.NOT_LOADED) return false;

        // Clutter is never protected: a refused cell inside a wall is a hole (the engine clears the
        // rest of multi-cell blocks and unsupported blocks anyway).
        int id = Blocks.stateId(here);
        boolean fragile = Blocks.clutter(id);

        if (protectEntities && !fragile && id != Blocks.air()
            && Blocks.hasBlockEntity(world, x, y, z)) return false;

        // A filler cell (part of a multi-cell block) records air and adopts its origin instead:
        // restoring the origin makes the engine re-place the whole block, rotation and fillers. The
        // two rows cannot conflict, since whichever restores second fails its verify.
        int filler = Blocks.stateFiller(here);
        if (filler != 0)
        {
            if (protectEntities && !fragile) return false;

            adopt(world, Blocks.originOf(x, y, z, filler), layer);
            here = Blocks.packState(Blocks.air(), 0, 0);
        }

        long packed = Blocks.pack(x, y, z);

        // Within one layer a position keeps ONE row (original prior, latest placed id); two rows
        // would restore in arbitrary order. Across layers multiple rows are intended (ensureOrder).
        Long2IntOpenHashMap map = indexFor(layer);
        int existing = map.getOrDefault(packed, -1);
        if (existing >= 0)
        {
            // Only the placed id changes (this also promotes a guard row).
            this.rows[existing] = this.rows[existing] & PRIOR_MASK | (long) placedId << PLACED_SHIFT;
            // First fluid claim wins: a later figure would see the already-drained cell.
            if (takesFluid) claimFluid(existing, fluidState);
            bury(world, x, y, z, placedId, id, layer);
            return true;
        }

        int row = append(map, packed, here, placedId, layer);
        if (takesFluid) claimFluid(row, fluidState);
        bury(world, x, y, z, placedId, id, layer);
        return true;
    }

    /**
     * Guards the cell under a covering write if the engine would revert it once buried (grass under a
     * solid opaque cube); see {@link #GUARD}.
     *
     * @param priorId equal to {@code placedId} (a rewrite or drain) buries nothing new
     */
    private void bury(World world, int x, int y, int z, int placedId, int priorId, int layer)
    {
        if (placedId == priorId || !Blocks.packable(y - 1) || !Blocks.covers(placedId)) return;

        long below = Blocks.pack(x, y - 1, z);
        Long2IntOpenHashMap map = indexFor(layer);
        // Already recorded: its prior is older than anything readable now.
        if (map.containsKey(below)) return;

        if (!Blocks.revertsWhenCovered(Blocks.idAt(world, x, y - 1, z))) return;

        long state = Blocks.stateAt(world, x, y - 1, z);
        if (state == Blocks.NOT_LOADED) return;

        append(map, below, state, GUARD, layer);
    }

    /**
     * Records the origin of a multi-cell block whose filler cell is being written, as
     * {@code terrain -> air} (the engine clears the rest of the block, possibly outside the figure).
     * Restoring the origin makes {@code setBlock} re-place the whole block. Skips positions this layer
     * already holds (their row predates any write).
     */
    private void adopt(World world, long packed, int layer)
    {
        Long2IntOpenHashMap map = indexFor(layer);
        if (map.containsKey(packed)) return;

        int x = Blocks.unpackX(packed);
        int y = Blocks.unpackY(packed);
        int z = Blocks.unpackZ(packed);

        long origin = Blocks.stateAt(world, x, y, z);
        if (origin == Blocks.NOT_LOADED || Blocks.stateId(origin) == Blocks.air()) return;

        // Fillers always name the origin directly; never walk chains.
        if (Blocks.stateFiller(origin) != 0) return;

        append(map, packed, origin, Blocks.air(), layer);
    }

    private int append(Long2IntOpenHashMap map, long packed, long prior, int placedId, int layer)
    {
        grow();

        this.positions[this.count] = packed;
        this.rows[this.count] = prior & PRIOR_MASK | (long) placedId << PLACED_SHIFT;
        setLayer(this.count, layer);
        // Invalidates any imposed order, which would never reach the new row.
        this.order = null;
        this.generations = null;
        map.put(packed, this.count);
        this.sealed = false;
        claimChunkOf(packed);
        return this.count++;
    }

    private void grow()
    {
        if (this.count < this.positions.length) return;

        int grown = Math.max(256, this.count * 2);
        this.positions = Arrays.copyOf(this.positions, grown);
        this.rows = Arrays.copyOf(this.rows, grown);
        if (this.fluidRows != null) this.fluidRows = Arrays.copyOf(this.fluidRows, grown);
        if (this.layers != null) this.layers = Arrays.copyOf(this.layers, grown);
    }

    /** Marks a row's fluid as owned; a row already claimed is left alone (first claim wins). */
    private void claimFluid(int row, int fluidState)
    {
        if (this.fluidRows == null)
        {
            if (this.positions.length == 0) return;
            this.fluidRows = new int[this.positions.length];
        }
        if (this.fluidRows[row] != FLUID_UNOWNED) return;
        this.fluidRows[row] = fluidState + 1;
    }

    /**
     * Sorts into chunk order, once when writing stops and before any restore, so restores walk one
     * chunk visit per chunk. Drops the lookup unless {@link #retainIndex}.
     */
    public void seal()
    {
        if (this.sealed) return;
        sort(0, this.count - 1);
        this.sealed = true;
        this.sortedTo = this.count;

        if (this.retainIndex) reindex();
        else this.index = newIndex(1);
    }

    /**
     * Keeps the lookup past {@link #seal}, for structures that can be re-planned while standing (tens
     * of thousands of "is there a row here" questions within a tick budget). Costs a map about the size
     * of the ledger, so off by default.
     */
    public void retainIndex(boolean value)
    {
        this.retainIndex = value;
        if (value && this.sealed && this.index[0].isEmpty() && this.count > 0) reindex();
    }

    /** After a sort or a load. */
    private void reindex()
    {
        this.index = newIndex(1);
        for (int i = 0; i < this.count; i++) indexFor(layerAt(i)).put(this.positions[i], i);
    }

    /** Layer zero; -1 on a sealed ledger without {@link #retainIndex}. */
    public int rowAt(long packed) {
        return rowAt(packed, 0);
    }

    /** -1 for a {@link #GUARD} row (not one of ours); use {@link #guardRowAt} to include guards. */
    public int rowAt(long packed, int layer)
    {
        Long2IntOpenHashMap map = peekIndex(layer);
        int row = map != null ? map.getOrDefault(packed, -1) : -1;
        return isGuard(row) ? -1 : row;
    }

    public int guardRowAt(long packed, int layer)
    {
        Long2IntOpenHashMap map = peekIndex(layer);
        return map != null ? map.getOrDefault(packed, -1) : -1;
    }

    public long priorAt(int row) {
        return row >= 0 && row < this.count ? this.rows[row] & PRIOR_MASK : Blocks.NOT_LOADED;
    }

    /** The id this ledger believes is standing at a row. */
    public int placedAt(int row) {
        return row >= 0 && row < this.count ? (int) (this.rows[row] >>> PLACED_SHIFT) : Blocks.air();
    }

    public long positionAt(int row) {
        return row >= 0 && row < this.count ? this.positions[row] : 0L;
    }

    /** A repaint: changes the id restore verifies against, keeping the prior. */
    public void setPlaced(int row, int placedId)
    {
        if (row < 0 || row >= this.count) return;
        this.rows[row] = this.rows[row] & PRIOR_MASK | (long) placedId << PLACED_SHIFT;
    }

    /**
     * Takes over one row (prior and fluid claim included) from another ledger when domes merge; the
     * source then {@link #forget}s it, so exactly one ledger restores the terrain.
     *
     * @param layer the donor's layer, so a merge does not flatten decorations onto their structure
     * @return whether a row was added or updated
     */
    public boolean adopt(long packed, long priorState, int placedId, int fluidSlot, int layer)
    {
        Long2IntOpenHashMap map = indexFor(layer);
        int existing = map.getOrDefault(packed, -1);
        if (existing >= 0)
        {
            // Keep our own prior: the earlier record is the terrain.
            this.rows[existing] = this.rows[existing] & PRIOR_MASK | (long) placedId << PLACED_SHIFT;
            if (fluidSlot != FLUID_UNOWNED) claimFluid(existing, fluidSlot - 1);
            return true;
        }

        int row = append(map, packed, priorState, placedId, layer);
        if (fluidSlot != FLUID_UNOWNED) claimFluid(row, fluidSlot - 1);
        return true;
    }

    /** The raw slot in the {@code +1} encoding {@link #adopt} expects. */
    public int fluidSlotAt(int row)
    {
        int[] fluids = this.fluidRows;
        return fluids != null && row >= 0 && row < this.count ? fluids[row] : FLUID_UNOWNED;
    }

    /**
     * Gives one position back (every layer, topmost first) if still owned; for positions a re-plan
     * orphaned. Rows stay but stop owing, so a later restore does not write twice.
     *
     * @return whether anything was written
     */
    public boolean restoreOne(World world, int settings, long packed)
    {
        if (world == null) return false;

        boolean wrote = false;
        for (int layer = this.index.length - 1; layer >= 0; layer--)
        {
            Long2IntOpenHashMap map = this.index[layer];
            if (map == null) continue;
            int row = map.getOrDefault(packed, -1);
            if (row >= 0 && restoreRow(world, settings, packed, row)) wrote = true;
        }
        return wrote;
    }

    private boolean restoreRow(World world, int settings, long packed, int row)
    {
        long prior = this.rows[row] & PRIOR_MASK;
        int verify = verifyFor(this.rows[row]);

        long[] one = { packed };
        long[] state = { prior };
        int[] check = { verify };
        int written = Blocks.restoreAll(world, one, state, check, 1, settings);

        int[] fluids = this.fluidRows;
        if (written > 0 && fluids != null && fluids[row] != FLUID_UNOWNED)
        {
            Fluids.restoreAll(world, one, new int[] { fluids[row] - 1 },
                new int[] { Blocks.stateId(prior) }, 1);
            fluids[row] = FLUID_UNOWNED;
        }

        // Stops owing whether or not the write landed (someone else's block means not ours).
        this.rows[row] = prior & PRIOR_MASK | (long) Blocks.stateId(prior) << PLACED_SHIFT;
        return written > 0;
    }

    /**
     * Stops owing a position (all layers) without touching the world, for positions another ledger
     * adopted. Rows are rewritten to placed == prior rather than compacted, so row indices stay valid.
     */
    public void forget(long packed)
    {
        for (Long2IntOpenHashMap map : this.index)
        {
            if (map != null) forgetRow(map.getOrDefault(packed, -1));
        }
    }

    /**
     * One row only. A hand-off walking rows must use this: forgetting by position would neuter
     * another layer's row before it is adopted.
     */
    public void forgetRow(int row)
    {
        if (row < 0 || row >= this.count) return;

        long prior = this.rows[row] & PRIOR_MASK;
        this.rows[row] = prior & PRIOR_MASK | (long) Blocks.stateId(prior) << PLACED_SHIFT;

        int[] fluids = this.fluidRows;
        if (fluids != null) fluids[row] = FLUID_UNOWNED;
    }

    /**
     * Keeps the row and claim but makes it owe air, for ground destroyed since (e.g. a floor over
     * terrain the domain carved). Unlike {@link #forgetRow}, which leaves our block standing forever,
     * restore still verifies our block and then clears it. The fluid claim is dropped.
     */
    public void voidRow(int row)
    {
        if (row < 0 || row >= this.count) return;

        this.rows[row] = Blocks.packState(Blocks.air(), 0, 0) & PRIOR_MASK
            | (this.rows[row] >>> PLACED_SHIFT) << PLACED_SHIFT;

        int[] fluids = this.fluidRows;
        if (fluids != null) fluids[row] = FLUID_UNOWNED;
    }

    // ======================== THE ORDER IT COMES BACK IN ========================
    /** How late a position is handed back (larger is later). Supplied by whoever knows the shape. */
    @FunctionalInterface
    public interface Rank
    {
        int of(int x, int y, int z);
    }

    /**
     * Gives the paced restore a rank order (so each tick's slice is a band of the structure, not a
     * chunk). Ties keep stored order, so a wavefront plane stays chunk-grouped. Ignored once the restore
     * has started (a mid-way permutation would re-offer passed rows).
     *
     * @param rank null for stored order
     */
    public void restoreOrder(@Nullable Rank rank)
    {
        this.order = null;
        this.generations = null;
        this.rank = rank;
        if (this.cursor != 0) return;
        ensureOrder();
    }

    /**
     * Builds the restore permutation: layer-major descending (mandatory; within a layer no two rows
     * share a position, so rank and chunk reorderings stay safe), then {@link Rank}, then row index.
     * A single-layer ledger with no rank builds nothing.
     */
    private void ensureOrder()
    {
        Rank byRank = this.rank;
        boolean layered = layered();
        if (this.count == 0 || (byRank == null && !layered)) return;

        seal();

        long[] keyed = new long[this.count];
        for (int i = 0; i < this.count; i++)
        {
            long packed = this.positions[i];
            long biased = RANK_BIAS;
            if (byRank != null)
            {
                int of = byRank.of(Blocks.unpackX(packed), Blocks.unpackY(packed), Blocks.unpackZ(packed));
                biased = Math.min(RANK_BIAS - 1, Math.max(-RANK_BIAS, of)) + RANK_BIAS;
            }
            // Inverted layer (topmost first) above 21 rank bits and 32 row bits; never the sign bit.
            long generation = MAX_LAYERS - 1 - layerAt(i);
            keyed[i] = generation << 53 | biased << 32 | i;
        }
        Arrays.sort(keyed);

        int[] walk = new int[this.count];
        for (int i = 0; i < this.count; i++) walk[i] = (int) keyed[i];
        this.order = walk;

        this.generations = layered ? boundaries(keyed) : null;
    }

    /**
     * Layer boundaries as offsets into {@link #order}. A slice must not straddle one: {@link #slice}
     * re-sorts into position order, which would interleave two rows of the same position.
     */
    private static int[] boundaries(long[] keyed)
    {
        int found = 0;
        int[] edges = new int[8];
        for (int i = 1; i < keyed.length; i++)
        {
            if (keyed[i] >>> 53 == keyed[i - 1] >>> 53) continue;
            if (found == edges.length) edges = Arrays.copyOf(edges, found * 2);
            edges[found++] = i;
        }
        if (found == edges.length) edges = Arrays.copyOf(edges, found + 1);
        edges[found++] = keyed.length;
        return Arrays.copyOf(edges, found);
    }

    private int generationEnd()
    {
        int[] edges = this.generations;
        if (edges == null) return this.count;

        for (int edge : edges)
        {
            if (edge > this.cursor) return edge;
        }
        return this.count;
    }

    /**
     * Gives back up to {@code budget} positions (never across a layer boundary), advancing a cursor.
     *
     * @return true when the ledger is fully spent
     */
    public boolean restoreSome(World world, int settings, int budget)
    {
        if (world == null) return true;
        seal();
        if (this.cursor >= this.count) return true;

        // A layered ledger needs its permutation even without a rank.
        if (this.order == null) ensureOrder();

        int end = (int) Math.min(generationEnd(), (long) this.cursor + Math.max(1, budget));
        int length = end - this.cursor;

        int[] rows = slice(this.cursor, end);
        long[] slice = new long[length];
        long[] prior = new long[length];
        int[] verify = new int[length];

        for (int i = 0; i < length; i++)
        {
            long row = this.rows[rows[i]];
            slice[i] = this.positions[rows[i]];
            prior[i] = row & PRIOR_MASK;
            verify[i] = verifyFor(row);
        }

        Blocks.restoreAll(world, slice, prior, verify, length, settings);
        restoreFluids(world, slice, rows, length);
        this.cursor = end;
        return this.cursor >= this.count;
    }

    /**
     * This tick's rows, ascending. After {@link #seal} ascending row is ascending position, so sorting
     * restores {@link Blocks#restoreAll}'s per-chunk runs (otherwise one closure per block).
     */
    private int[] slice(int from, int to)
    {
        int[] rows = new int[to - from];
        int[] walk = this.order;

        if (walk == null || walk.length < this.count)
        {
            for (int i = 0; i < rows.length; i++) rows[i] = from + i;
            return rows;
        }

        System.arraycopy(walk, from, rows, 0, rows.length);
        Arrays.sort(rows);
        return rows;
    }

    /**
     * Restores fluid for the slice's claimed rows only (compacted, keeping chunk order). Verifies against
     * the prior block id: the block restore has already run, so an owned cell now holds the prior and
     * a cell someone built in since must not be flooded.
     */
    private void restoreFluids(World world, long[] slice, int[] rows, int length)
    {
        int[] fluids = this.fluidRows;
        if (fluids == null) return;

        int claimed = 0;
        for (int i = 0; i < length; i++)
        {
            if (fluids[rows[i]] != FLUID_UNOWNED) claimed++;
        }
        if (claimed == 0) return;

        long[] positions = new long[claimed];
        int[] states = new int[claimed];
        int[] verify = new int[claimed];
        int at = 0;

        for (int i = 0; i < length; i++)
        {
            int slot = fluids[rows[i]];
            if (slot == FLUID_UNOWNED) continue;
            positions[at] = slice[i];
            states[at] = slot - 1;
            verify[at] = Blocks.stateId(this.rows[rows[i]] & PRIOR_MASK);
            at++;
        }
        Fluids.restoreAll(world, positions, states, verify, claimed);
    }

    /** Unpaced restore; loops because each slice stops at a layer boundary. */
    public boolean restore(World world, int settings)
    {
        while (!restoreSome(world, settings, Integer.MAX_VALUE))
        {
            // restoreSome always advances the cursor past at least one row, so this terminates.
        }
        return true;
    }

    /**
     * A serialization view. Shares arrays when sealed (read and discarded within the save, and sealed
     * arrays are never written again); copies otherwise.
     */
    public BlockLedger snapshot()
    {
        BlockLedger copy = new BlockLedger();
        copy.count = this.count;
        copy.cursor = this.cursor;
        copy.sealed = this.sealed;
        copy.sortedTo = this.sealed ? this.sortedTo : 0;
        copy.layerMask = this.layerMask;

        // Unsealed: copy, because the encoder seals (sorts) the copy, which would corrupt a live build.
        if (this.sealed)
        {
            copy.positions = this.positions;
            copy.rows = this.rows;
            copy.fluidRows = this.fluidRows;
            copy.layers = this.layers;
        }
        else
        {
            copy.positions = Arrays.copyOf(this.positions, this.count);
            copy.rows = Arrays.copyOf(this.rows, this.count);
            copy.fluidRows = this.fluidRows != null ? Arrays.copyOf(this.fluidRows, this.count) : null;
            copy.layers = this.layers != null ? Arrays.copyOf(this.layers, this.count) : null;
        }
        return copy;
    }

    /** Forgets everything (and releases the claim) without touching the world. */
    public void discard()
    {
        unclaim();
        this.positions = NO_LONGS;
        this.rows = NO_LONGS;
        this.fluidRows = null;
        this.layers = null;
        this.layerMask = 1;
        this.count = 0;
        this.cursor = 0;
        this.sealed = true;
        this.sortedTo = 0;
        this.order = null;
        this.generations = null;
        this.rank = null;
        this.index = newIndex(1);
    }

    // ======================== PERSISTENCE ========================
    // Whether to save is the owner's decision (size). Row ids are asset indices that can shift between
    // sessions; restore's verify then fails and leaves blocks alone, which is the safe direction.
    public long[] savedPositions() {
        return this.count == this.positions.length ? this.positions : Arrays.copyOf(this.positions, this.count);
    }

    public long[] savedRows() {
        return this.count == this.rows.length ? this.rows : Arrays.copyOf(this.rows, this.count);
    }

    /** Null (the normal case) when nothing drained. */
    @Nullable
    public int[] savedFluids()
    {
        if (this.fluidRows == null) return null;
        return this.count == this.fluidRows.length
            ? this.fluidRows : Arrays.copyOf(this.fluidRows, this.count);
    }

    /**
     * Rebuilds a ledger from disk, already sealed (saved sorted). Fluid or layer arrays shorter than the
     * positions are dropped rather than padded (a partial map is worse than none).
     */
    public void restoreSaved(@Nullable long[] positions, @Nullable long[] rows, @Nullable int[] fluids,
                             @Nullable byte[] layers)
    {
        this.positions = positions != null ? positions : NO_LONGS;
        this.rows = rows != null ? rows : NO_LONGS;
        this.count = Math.min(this.positions.length, this.rows.length);
        this.fluidRows = fluids != null && fluids.length >= this.count ? fluids : null;
        this.layers = layers != null && layers.length >= this.count ? layers : null;
        this.cursor = 0;
        this.sealed = true;
        this.sortedTo = this.count;
        this.order = null;
        this.generations = null;
        this.rank = null;
        this.index = newIndex(1);

        this.layerMask = 1;
        byte[] rowLayers = this.layers;
        if (rowLayers != null)
        {
            for (int i = 0; i < this.count; i++) this.layerMask |= 1 << rowLayers[i];
        }
    }

    /** Null (the normal case) when everything is layer zero. */
    @Nullable
    public byte[] savedLayers()
    {
        if (this.layers == null) return null;
        return this.count == this.layers.length ? this.layers : Arrays.copyOf(this.layers, this.count);
    }

    // ======================== SORTING PARALLEL ARRAYS ========================
    // Hand-written quicksort: library sorts would need boxed keys or a permutation pass.
    private void sort(int low, int high)
    {
        while (low < high)
        {
            // Small runs are usually near-sorted (capture is a scan order).
            if (high - low < 16)
            {
                insertion(low, high);
                return;
            }

            long pivot = this.positions[low + (high - low) / 2];
            int i = low;
            int j = high;

            while (i <= j)
            {
                while (this.positions[i] < pivot) i++;
                while (this.positions[j] > pivot) j--;
                if (i > j) break;
                swap(i++, j--);
            }

            // Recurse on the smaller side so the stack stays logarithmic.
            if (j - low < high - i)
            {
                sort(low, j);
                low = i;
            }
            else
            {
                sort(i, high);
                high = j;
            }
        }
    }

    private void insertion(int low, int high)
    {
        int[] fluids = this.fluidRows;
        byte[] rowLayers = this.layers;

        for (int i = low + 1; i <= high; i++)
        {
            long position = this.positions[i];
            long row = this.rows[i];
            int fluid = fluids != null ? fluids[i] : 0;
            byte layer = rowLayers != null ? rowLayers[i] : 0;
            int j = i - 1;
            while (j >= low && this.positions[j] > position)
            {
                this.positions[j + 1] = this.positions[j];
                this.rows[j + 1] = this.rows[j];
                if (fluids != null) fluids[j + 1] = fluids[j];
                if (rowLayers != null) rowLayers[j + 1] = rowLayers[j];
                j--;
            }
            this.positions[j + 1] = position;
            this.rows[j + 1] = row;
            if (fluids != null) fluids[j + 1] = fluid;
            if (rowLayers != null) rowLayers[j + 1] = layer;
        }
    }

    private void swap(int a, int b)
    {
        long position = this.positions[a];
        this.positions[a] = this.positions[b];
        this.positions[b] = position;

        long row = this.rows[a];
        this.rows[a] = this.rows[b];
        this.rows[b] = row;

        int[] fluids = this.fluidRows;
        if (fluids != null)
        {
            int fluid = fluids[a];
            fluids[a] = fluids[b];
            fluids[b] = fluid;
        }

        byte[] rowLayers = this.layers;
        if (rowLayers == null) return;

        byte layer = rowLayers[a];
        rowLayers[a] = rowLayers[b];
        rowLayers[b] = layer;
    }
}
