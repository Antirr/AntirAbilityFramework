package me.antir.abilityframework.builtin.ability.data.world;

import com.hypixel.hytale.assetstore.map.BlockTypeAssetMap;
import com.hypixel.hytale.assetstore.map.DefaultAssetMap;
import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.iterator.BlockIterator;
import com.hypixel.hytale.math.raycast.RaycastAABB;
import com.hypixel.hytale.math.shape.Box;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.builtin.randomtick.procedures.SpreadToProcedure;
import com.hypixel.hytale.protocol.BlockMaterial;
import com.hypixel.hytale.protocol.DrawType;
import com.hypixel.hytale.protocol.Opacity;
import com.hypixel.hytale.server.core.asset.type.blockhitbox.BlockBoundingBoxes;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.RotationTuple;
import com.hypixel.hytale.server.core.asset.type.buildertool.config.BlockTypeListAsset;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.BlockOperations;
import com.hypixel.hytale.server.core.universe.world.chunk.heightmap.HeightmapColumn;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.lighting.ChunkLightingManager;
import com.hypixel.hytale.server.core.universe.world.lighting.LightCalculation;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.util.FillerBlockUtil;
import com.hypixel.hytale.logger.HytaleLogger;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.joml.Vector3i;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * The one place blocks are written. Writes must go through {@code world.execute} (system ticks race the
 * world thread otherwise, and lighting, physics and clients never hear of the change) and through the
 * section entity ({@code BlockOperations.setBlock}).
 *
 * <p>Air's id is an asset index that shifts between runs, so it is resolved lazily.
 */
public final class Blocks
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    private static int airId = Integer.MIN_VALUE;

    private Blocks() {}

    public static int air()
    {
        int id = airId;
        if (id == Integer.MIN_VALUE)
        {
            int index = BlockType.getAssetMap().getIndex(BlockType.EMPTY_KEY);
            // Asked too early; -1 is not a writable id.
            id = index < 0 ? BlockType.EMPTY_ID : index;
            airId = id;
        }
        return id;
    }

    @Nullable
    public static BlockType type(String name)
    {
        int index = id(name);
        return index == Integer.MIN_VALUE ? null : BlockType.getAssetMap().getAsset(index);
    }

    /**
     * The asset a write must carry: never null. {@code BlockOperations.setBlock} dereferences it after
     * the palette write, so a null leaves the block changed but lighting, heightmap and clients untold.
     * Unknown ids fall back to {@link BlockType#EMPTY}.
     */
    private static BlockType assetFor(int id, @Nullable BlockType supplied)
    {
        if (supplied != null) return supplied;

        BlockType type = BlockType.getAssetMap() != null ? BlockType.getAssetMap().getAsset(id) : null;
        return type != null ? type : BlockType.EMPTY;
    }

    /** {@link Integer#MIN_VALUE} when unknown. */
    public static int id(String name)
    {
        if (name == null || name.isEmpty() || BlockType.getAssetMap() == null) return Integer.MIN_VALUE;
        int index = BlockType.getAssetMap().getIndex(name);
        return index < 0 ? Integer.MIN_VALUE : index;
    }

    // ======================== THE SECTION THAT OWNS A BLOCK ========================
    // Section lookup is a locked grid read, so it is paid per section per run through a BlockColumn.
    /**
     * Writes one block through its section. World coordinates, not chunk-local: the light invalidation
     * derives its chunk from them.
     *
     * @return whether the palette actually changed
     */
    static boolean write(BlockColumn column, int x, int y, int z, int id, BlockType asset,
                         int rotation, int filler, int settings)
    {
        Ref<ChunkStore> section = column.section(y);
        return section != null && BlockOperations.setBlock(column.chunks(), section,
            x, y, z, id, asset, rotation, filler, settings);
    }

    /**
     * Writes a block deferred onto the world thread.
     *
     * @return false when the chunk is not loaded (normal at the world edge)
     */
    public static boolean set(World world, int x, int y, int z, int id, @Nullable BlockType type, int settings)
    {
        if (world == null) return false;

        BlockColumn column = columnAt(world, x, z);
        if (column == null) return false;

        BlockType asset = assetFor(id, type);
        // Refreshed even for one block: many single writes into one section can cross the 1024
        // threshold together (see TELLING THE CLIENT).
        world.execute(() ->
        {
            write(column, x, y, z, id, asset, 0, 0, settings);
            TouchedSections.refresh(column, y);
        });
        return true;
    }

    public static boolean clear(World world, int x, int y, int z, int settings) {
        return set(world, x, y, z, air(), null, settings);
    }

    // ======================== BULK ========================
    // Chunk lookup and world-thread closures are paid once per chunk, not per block.
    /**
     * Packs a world position with chunk coordinates in the high bits, so a numeric sort groups by chunk.
     * 20 bits per chunk axis, 14 bits of SIGNED height ({@link #MIN_PACKED_Y}..{@link #MAX_PACKED_Y}):
     * a cubic world has sections below zero and above 320. Check {@link #packable} first; a Y outside
     * the range wraps.
     */
    public static long pack(int x, int y, int z)
    {
        long chunkX = (x >> 5) & 0xFFFFFL;
        long chunkZ = (z >> 5) & 0xFFFFFL;
        return chunkX << 44 | chunkZ << 24 | (long) (x & 31) << 19 | (long) (z & 31) << 14 | y & 0x3FFFL;
    }

    /** The heights {@link #pack} can hold. */
    public static final int MIN_PACKED_Y = -(1 << 13);
    public static final int MAX_PACKED_Y = (1 << 13) - 1;

    public static boolean packable(int y) {
        return y >= MIN_PACKED_Y && y <= MAX_PACKED_Y;
    }

    public static int unpackX(long packed) {
        return (int) (packed >>> 44) << 12 >> 12 << 5 | (int) (packed >> 19 & 31);
    }

    public static int unpackZ(long packed) {
        return (int) (packed >> 24 & 0xFFFFFL) << 12 >> 12 << 5 | (int) (packed >> 14 & 31);
    }

    /** Sign-extends the 14-bit height. */
    public static int unpackY(long packed) {
        return (int) packed << 18 >> 18;
    }

    /** The chunk half of a packed position. */
    public static long chunkKey(long packed) {
        return packed >>> 24;
    }

    // ======================== TELLING THE CLIENT ========================
    // ChunkSystems.ReplicateChanges sends explicit deltas below 1024 changed positions per section per
    // tick, but at or above it re-sends a CACHED SetChunk packet that BlockSection.set never
    // invalidates. A big crater would then show the old terrain client-side forever (air over air is
    // no change, so nothing resends). Every write path therefore invalidates touched sections inside
    // the same world-thread closure as its writes, through a TouchedSections.

    /**
     * Marks a cell as block-ticking so its occupant (e.g. restored fluid) settles. One site for an
     * engine API that has moved before.
     *
     * @return false for an unloaded chunk or a cell already ticking
     */
    public static boolean wake(@Nullable BlockColumn column, int x, int y, int z)
    {
        if (column == null) return false;

        BlockSection section = column.blocks(y);
        // World coordinates; setTicking masks them.
        return section != null && section.setTicking(x, y, z, true);
    }

    /**
     * Clears every packed position, one chunk visit per chunk. Sorts {@code packed} in place.
     *
     * @return positions in loaded chunks (written)
     */
    public static int clearAll(World world, long[] packed, int count, int settings)
    {
        if (world == null || packed == null || count <= 0) return 0;

        Arrays.sort(packed, 0, count);

        int air = air();
        long[] states = new long[count];
        Arrays.fill(states, packState(air, 0, 0));
        BlockType[] assets = new BlockType[count];
        Arrays.fill(assets, assetFor(air, null));
        return writeRuns(world, packed, states, assets, null, count, settings);
    }

    /** Splits chunk-sorted positions into one {@link #writeRun} per chunk. The arrays are parallel. */
    private static int writeRuns(World world, long[] positions, long[] states, @Nullable BlockType[] assets,
                                 @Nullable int[] verify, int count, int settings)
    {
        int written = 0;
        int start = 0;

        while (start < count)
        {
            long key = chunkKey(positions[start]);

            int end = start + 1;
            while (end < count && chunkKey(positions[end]) == key) end++;

            written += writeRun(world, positions, states, assets, verify, start, end, settings);
            start = end;
        }
        return written;
    }

    /**
     * One chunk: one lookup, one closure, then one ranged relight over the span the writes reached
     * (per-block invalidation re-floods the 3x3 neighbourhood each time).
     *
     * @param assets per entry, or null to resolve each on the world thread
     * @param verify as in {@link #restoreAll}
     */
    private static int writeRun(World world, long[] positions, long[] states, @Nullable BlockType[] assets,
                                @Nullable int[] verify, int from, int to, int settings)
    {
        BlockColumn column = columnAt(world, unpackX(positions[from]), unpackZ(positions[from]));
        if (column == null) return 0;

        // Column corner; add the packed low five bits for world coordinates.
        int originX = unpackX(positions[from]) & ~31;
        int originZ = unpackZ(positions[from]) & ~31;
        // Copied: the caller may reuse the scratch array before the world thread runs.
        long[] runPositions = Arrays.copyOfRange(positions, from, to);
        long[] runStates = Arrays.copyOfRange(states, from, to);
        BlockType[] runAssets = assets != null ? Arrays.copyOfRange(assets, from, to) : null;
        int[] runVerify = verify != null ? Arrays.copyOfRange(verify, from, to) : null;

        world.execute(() ->
        {
            TouchedSections sections = new TouchedSections();
            Span span = new Span(column);
            // The engine offers no way to suspend per-block relighting; the Span relight keeps
            // lighting correct, at some throughput cost.
            for (int i = 0; i < runPositions.length; i++)
            {
                long position = runPositions[i];
                int lx = (int) (position >> 19 & 31);
                int lz = (int) (position >> 14 & 31);
                int y = unpackY(position);

                long packed = runStates[i];
                int id = stateId(packed);
                int expect = runVerify != null ? runVerify[i] : Integer.MIN_VALUE;

                // Verified on the world thread at write time, not at schedule time.
                if (expect == VERIFY_CHANGED)
                {
                    // Guard row: unchanged means no write.
                    if (column.blockIdOrAir(originX | lx, y, originZ | lz) == id) continue;
                }
                else if (expect != Integer.MIN_VALUE && column.blockIdOrAir(originX | lx, y, originZ | lz) != expect) continue;

                span.fold(lx, y, lz);
                write(column, originX | lx, y, originZ | lz, id, runAssets != null ? runAssets[i] : assetFor(id, null),
                    stateRotation(packed), stateFiller(packed), settings);
                // After the write: a cleared surface lowers the height (admitting sky light), a build raises it.
                span.foldHeight(lx, lz);
                sections.mark(y);
            }
            relight(world, column, span);
            sections.refresh(column);
        });
        return runPositions.length;
    }

    /** Max entries per {@link #writeAll} call (24-bit index field in the sort key). */
    public static final int MAX_BATCH = 0xFFFFFF;

    /**
     * Writes every position, one chunk visit per chunk (the build's counterpart to {@link #clearAll}).
     *
     * <p>The arrays are not sorted (ids are parallel); a scratch permutation keyed {@code chunkKey} in the
     * high 40 bits and entry index in the low 24 is sorted instead. Within-chunk order is not kept.
     * Batches over {@link #MAX_BATCH} are split, never truncated.
     *
     * @param types parallel assets; null entries are resolved
     * @return positions in loaded chunks (written)
     */
    public static int writeAll(World world, long[] positions, int[] blocks, @Nullable BlockType[] types,
                               int count, int settings)
    {
        if (world == null || positions == null || blocks == null || count <= 0) return 0;

        if (count > MAX_BATCH)
        {
            return writeAll(world, positions, blocks, types, MAX_BATCH, settings)
                + writeAll(world, Arrays.copyOfRange(positions, MAX_BATCH, count),
                    Arrays.copyOfRange(blocks, MAX_BATCH, count),
                    types != null ? Arrays.copyOfRange(types, MAX_BATCH, count) : null,
                    count - MAX_BATCH, settings);
        }

        long[] order = new long[count];
        for (int i = 0; i < count; i++) order[i] = orderKey(positions[i], i);

        // Signed sort: negative chunks reorder groups relative to each other, which does not matter.
        Arrays.sort(order);

        // Permuted into chunk order, with assets resolved (per entry, never null) before any closure.
        long[] sorted = new long[count];
        long[] states = new long[count];
        BlockType[] assets = new BlockType[count];
        for (int i = 0; i < count; i++)
        {
            int entry = orderEntry(order[i]);
            int id = blocks[entry];
            sorted[i] = positions[entry];
            states[i] = packState(id, 0, 0);
            assets[i] = assetFor(id, types != null ? types[entry] : null);
        }
        return writeRuns(world, sorted, states, assets, null, count, settings);
    }

    /** Sort key: {@code chunkKey} above, entry index in the low 24 bits (see {@link #writeAll}). */
    static long orderKey(long packed, int entry) {
        return chunkKey(packed) << 24 | entry & 0xFFFFFF;
    }

    static int orderEntry(long key) {
        return (int) (key & 0xFFFFFF);
    }

    /**
     * A tick's pending writes, flushed as one chunk-grouped pass (the palette counterpart of
     * {@code Drains}). Flushing keeps the arrays, so a batch may be reused across ticks.
     */
    public static final class Batch
    {
        private static final long[] NO_LONGS = new long[0];
        private static final int[] NO_INTS = new int[0];
        private static final BlockType[] NO_TYPES = new BlockType[0];

        private long[] positions = NO_LONGS;
        private int[] blocks = NO_INTS;
        private BlockType[] types = NO_TYPES;
        private int count;

        /** The caller supplies the asset it already holds, avoiding a lookup per entry at flush. */
        public void add(long packed, int blockId, @Nullable BlockType type)
        {
            if (this.count == this.positions.length)
            {
                int capacity = Math.max(256, this.count * 2);
                this.positions = Arrays.copyOf(this.positions, capacity);
                this.blocks = Arrays.copyOf(this.blocks, capacity);
                this.types = Arrays.copyOf(this.types, capacity);
            }

            this.positions[this.count] = packed;
            this.blocks[this.count] = blockId;
            this.types[this.count] = type;
            this.count++;
        }

        public int flush(World world, int settings)
        {
            if (this.count == 0) return 0;

            int written = writeAll(world, this.positions, this.blocks, this.types, this.count, settings);
            // Do not pin assets in a kept batch.
            Arrays.fill(this.types, 0, this.count, null);
            this.count = 0;
            return written;
        }
    }

    /**
     * Sections a bulk write dirtied in one column, including those between a column's old and new height
     * (sky light), which is why each position is folded before and after its write.
     */
    private static final class Span
    {
        private int min = Integer.MAX_VALUE;
        private int max = Integer.MIN_VALUE;
        // Resolved once per run.
        @Nullable
        private final HeightmapColumn heights;
        /** Where an empty column's sky light starts: its lowest loaded section, at any height. */
        private final int floor;

        Span(BlockColumn column)
        {
            this.heights = column.heights();
            this.floor = ChunkUtil.indexSection(column.lowestY());
        }

        /** The block's section and the section its column height is in. */
        void fold(int lx, int y, int lz)
        {
            fold(ChunkUtil.indexSection(y));
            foldHeight(lx, lz);
        }

        void foldHeight(int lx, int lz)
        {
            if (this.heights == null) return;

            // An empty column reports MIN_VALUE; like the engine, relight from its lowest loaded section.
            int height = this.heights.getHeight(lx, lz);
            fold(height == Integer.MIN_VALUE ? this.floor : ChunkUtil.indexSection(height));
        }

        private void fold(int section)
        {
            if (section < this.min) this.min = section;
            if (section > this.max) this.max = section;
        }

        boolean isEmpty() {
            return this.min > this.max;
        }
    }

    /** Queues one ranged relight for the span (each invalidation walks the 3x3 chunk neighbourhood). */
    private static void relight(World world, BlockColumn column, Span span)
    {
        if (world == null || column == null || span.isEmpty()) return;

        ChunkLightingManager lighting = world.getChunkLighting();
        if (lighting == null) return;

        LightCalculation calculation = lighting.getLightCalculation();
        if (calculation == null) return;

        // Clamped to what the column has loaded, as the engine's own per-block invalidation does.
        int from = Math.max(span.min, ChunkUtil.indexSection(column.lowestY()));
        int to = Math.min(span.max, ChunkUtil.indexSection(column.highestY()));
        if (from > to) return;

        calculation.invalidateLightInChunkSections(world.getChunkStore(), column.chunkX(), column.chunkZ(), from, to + 1);
    }

    // ======================== FULL BLOCK STATE ========================
    // A block is id, rotation and filler (three palettes). Restoring ids alone would snap every
    // stair, log and fence to default facing.
    /** {@link #stateAt} for an unloaded chunk; not a legal packed state. */
    public static final long NOT_LOADED = Long.MIN_VALUE;

    /**
     * Verify entry for a guard row: restore only if the current id differs from the recorded one
     * (most guard rows write nothing). {@code MIN_VALUE} already means "unconditional".
     */
    public static final int VERIFY_CHANGED = Integer.MIN_VALUE + 1;

    public static long packState(int id, int rotation, int filler) {
        return (long) id << 24 | (long) (filler & 0xFFFF) << 8 | rotation & 0xFF;
    }

    public static int stateId(long state) {
        return (int) (state >>> 24);
    }

    public static int stateFiller(long state) {
        return (int) (state >> 8 & 0xFFFF);
    }

    public static int stateRotation(long state) {
        return (int) (state & 0xFF);
    }

    /** Id, rotation and filler packed, or {@link #NOT_LOADED}. */
    public static long stateAt(World world, int x, int y, int z)
    {
        BlockColumn column = columnAt(world, x, z);
        if (column == null) return NOT_LOADED;

        // A missing section is past the world (or, in a cubic world, not loaded yet): never air, or a
        // writer would treat the void as space to move into.
        BlockSection section = column.blocks(y);
        if (section == null) return NOT_LOADED;

        return packState(section.get(x, y, z), section.getRotationIndex(x, y, z), section.getFiller(x, y, z));
    }

    /**
     * Whether a position carries a block component entity (chest, interaction state), whose contents
     * cannot be restored, so restoring writers must refuse such positions.
     */
    public static boolean hasBlockEntity(World world, int x, int y, int z)
    {
        BlockColumn column = columnAt(world, x, z);
        return column != null && column.hasBlockEntity(x, y, z);
    }

    /**
     * Writes every position back to its recorded state, one chunk visit per chunk. {@code positions}
     * must already be sorted, with {@code state} parallel.
     *
     * @param verify parallel: write only if the position still holds this id (so later edits are left
     *               alone); null or {@link Integer#MIN_VALUE} writes unconditionally;
     *               {@link #VERIFY_CHANGED} for guard rows
     * @return positions queued
     */
    public static int restoreAll(World world, long[] positions, long[] state, @Nullable int[] verify,
                                 int count, int settings)
    {
        if (world == null || positions == null || state == null || count <= 0) return 0;

        return writeRuns(world, positions, state, null, verify, count, settings);
    }

    /**
     * Whether a position holds something a carve should spend budget on.
     *
     * <ul>
     * <li>Out of world: {@link #pack} masks y, so a negative y would write far above.</li>
     * <li>Unloaded or air: skipped so budgets reach terrain, and so a capped carve finishes by skipping
     *     what earlier passes cleared.</li>
     * <li>Indestructible or claimed: reads as nothing to remove, so carves stop at barriers.</li>
     * </ul>
     *
     * <p>Not asked: containers (breaking is fine; restoring writers check {@link #hasBlockEntity}),
     * solidity (clutter must be removed too, or carves leave floating grass; see {@link #isSolid}),
     * fluids (separate palette, {@link Fluids}).
     */
    public static boolean breakable(@Nullable World world, int x, int y, int z)
    {
        if (world == null) return false;

        BlockColumn column = columnAt(world, x, z);
        return column != null && breakable(world, column, x, y, z);
    }

    /** With the column already found; the world is needed for the claim check. */
    public static boolean breakable(@Nullable World world, BlockColumn column, int x, int y, int z)
    {
        if (!breakable(column, x, y, z)) return false;

        // Last: the only check that touches a map.
        return !BlockClaims.claimed(world, x, y, z);
    }

    /** Block-type checks only (no claim), for callers without a world. */
    public static boolean breakable(BlockColumn column, int x, int y, int z)
    {
        int id = column.blockIdOrAir(x, y, z);
        return id != air() && !indestructible(id);
    }

    public static boolean hasBlockEntity(BlockColumn column, int x, int y, int z) {
        return column.hasBlockEntity(x, y, z);
    }

    /**
     * Whether a block is clutter: drawn but not solid (grass, flowers, torches, vines), which the engine
     * marks {@link BlockMaterial#Empty} like air. Builds may write over it, or a meadow perforates every
     * dome. Air answers false.
     */
    public static boolean clutter(int id)
    {
        if (id == air() || BlockType.getAssetMap() == null) return false;

        BlockType type = BlockType.getAssetMap().getAsset(id);
        // A broken id (no asset) counts as substantial, so builds decline it.
        return type != null && type.getMaterial() != BlockMaterial.Solid;
    }

    /**
     * Whether placing this block buries the cell below: the engine's (unexposed)
     * {@code SpreadToProcedure.onRandomTick} test for a solid opaque cube above. Checked at write time,
     * the only moment the burial is known; see {@link BlockLedger#capture}.
     */
    public static boolean covers(int id)
    {
        if (id < 0 || id == air() || BlockType.getAssetMap() == null) return false;

        BlockType type = BlockType.getAssetMap().getAsset(id);
        return type != null
            && type.getMaterial() == BlockMaterial.Solid
            && type.getOpacity() == Opacity.Solid
            && (type.getDrawType() == DrawType.Cube || type.getDrawType() == DrawType.CubeWithModel);
    }

    /**
     * Whether the engine rewrites this block once covered: {@code SpreadTo} only, the one procedure with
     * a {@code RevertBlock} (others change regardless of cover, and undoing them would rewind the world).
     */
    public static boolean revertsWhenCovered(int id)
    {
        if (id < 0 || id == air() || BlockType.getAssetMap() == null) return false;

        BlockType type = BlockType.getAssetMap().getAsset(id);
        return type != null && type.getRandomTickProcedure() instanceof SpreadToProcedure;
    }

    /** The packed origin of a filler cell's block (the filler value is the offset back to it). */
    public static long originOf(int x, int y, int z, int filler)
    {
        return pack(x - FillerBlockUtil.unpackX(filler),
            y - FillerBlockUtil.unpackY(filler),
            z - FillerBlockUtil.unpackZ(filler));
    }

    // ======================== NAMED BLOCK SETS ========================
    // Engine BlockTypeList assets (AllScatter, Soils, Rock, TreeLeaves, Ores, project lists) define
    // block sets; a named list cannot be wrong about its own contents the way a heuristic can.
    /**
     * Dense member arrays by list id, built lazily (ids are asset indices, valid only once assets load).
     * Concurrent; a racing duplicate build is harmless.
     */
    private static final ConcurrentHashMap<String, boolean[]> LISTS = new ConcurrentHashMap<>();

    /** An unresolvable list: no members (warned once, then cached). */
    private static final boolean[] NO_MEMBERS = new boolean[0];

    /** Membership in a {@code BlockTypeList}; a null or empty list id matches everything. */
    public static boolean inList(@Nullable String listId, int id)
    {
        if (listId == null || listId.isEmpty()) return true;

        boolean[] members = LISTS.computeIfAbsent(listId, Blocks::buildList);
        return id >= 0 && id < members.length && members[id];
    }

    private static boolean[] buildList(String listId)
    {
        DefaultAssetMap<String, BlockTypeListAsset> map = BlockTypeListAsset.getAssetMap();
        BlockTypeListAsset list = map != null ? map.getAsset(listId) : null;
        if (list == null)
        {
            LOGGER.at(Level.WARNING).log("Block list '%s' names no BlockTypeList asset; nothing will"
                + " match it", listId);
            return NO_MEMBERS;
        }

        BlockTypeAssetMap<String, BlockType> blocks = BlockType.getAssetMap();
        if (blocks == null) return NO_MEMBERS;

        boolean[] members = new boolean[blocks.getNextIndex()];
        int found = 0;
        for (String key : list.getBlockTypeKeys())
        {
            int id = id(key);
            // Entries for blocks this server does not ship are skipped.
            if (id == Integer.MIN_VALUE || id >= members.length) continue;
            members[id] = true;
            found++;
            found += states(blocks.getAsset(id), members);
        }

        if (found == 0)
        {
            LOGGER.at(Level.WARNING).log("Block list '%s' resolved none of its %s entries", listId,
                list.getBlockTypeKeys().size());
        }
        return members;
    }

    /**
     * Adds every state of a listed block (lit furnace, dyed veil) as a member, returning how many. Without
     * this a protected block becomes breakable once dyed, and state keys are engine-generated so files
     * cannot list them. One level deep (the engine does not nest states).
     */
    private static int states(@Nullable BlockType type, boolean[] members)
    {
        if (type == null || type.getState() == null) return 0;

        Set<String> names = type.getState().getStateNames();
        if (names == null) return 0;

        int added = 0;
        for (String state : names)
        {
            int id = id(type.getBlockKeyForState(state));
            if (id == Integer.MIN_VALUE || id < 0 || id >= members.length || members[id]) continue;
            members[id] = true;
            added++;
        }
        return added;
    }

    // ======================== INDESTRUCTIBLE SETS ========================
    // Blocks no ability may remove, declared as BlockTypeList assets by their owners: one array lookup
    // by block type (see BlockClaims for protection by position).
    /** Written at setup, read on the block path. */
    private static volatile String[] indestructibleLists = new String[0];

    /** Union of those lists; null when it needs rebuilding. */
    private static volatile boolean[] indestructible;

    /**
     * Protects a list's members from ability destruction. Setup-time, additive, idempotent; the
     * framework protects nothing itself. Does not affect {@link BlockPlan}/{@link BlockLedger} writes
     * (structures must build and restore their own blocks).
     */
    public static synchronized void protectList(@Nullable String listId)
    {
        if (listId == null || listId.isEmpty()) return;

        for (String existing : indestructibleLists)
        {
            if (existing.equals(listId)) return;
        }

        String[] grown = Arrays.copyOf(indestructibleLists, indestructibleLists.length + 1);
        grown[indestructibleLists.length] = listId;
        indestructibleLists = grown;
        indestructible = null;
    }

    /** Per-block hot path; with nothing registered, one volatile read. */
    public static boolean indestructible(int id)
    {
        if (indestructibleLists.length == 0) return false;

        boolean[] members = indestructible;
        if (members == null) members = buildIndestructible();
        return id >= 0 && id < members.length && members[id];
    }

    /**
     * Drops cached sets. Must be called when block or list assets reload: ids are asset indices, so
     * stale sets would protect whatever inherited them.
     */
    public static void invalidateLists()
    {
        LISTS.clear();
        indestructible = null;
    }

    private static synchronized boolean[] buildIndestructible()
    {
        // Double-checked under the lock.
        boolean[] existing = indestructible;
        if (existing != null) return existing;

        BlockTypeAssetMap<String, BlockType> blocks = BlockType.getAssetMap();
        if (blocks == null) return NO_MEMBERS;

        boolean[] merged = new boolean[blocks.getNextIndex()];
        for (String listId : indestructibleLists)
        {
            boolean[] members = LISTS.computeIfAbsent(listId, Blocks::buildList);
            int width = Math.min(members.length, merged.length);
            for (int id = 0; id < width; id++)
            {
                if (members[id]) merged[id] = true;
            }
        }

        indestructible = merged;
        return merged;
    }

    /** Air or clutter ({@code Replace: Air}). Unloaded answers false (never write blind). */
    public static boolean vacant(@Nullable World world, int x, int y, int z)
    {
        if (world == null) return false;

        int id = idAt(world, x, y, z);
        if (id == Integer.MIN_VALUE) return false;
        return id == air() || clutter(id);
    }

    /** {@link Integer#MIN_VALUE} when unloaded (deliberately not air; the caller decides). */
    public static int idAt(World world, int x, int y, int z)
    {
        // A missing section counts as unloaded too (see stateAt).
        BlockColumn column = columnAt(world, x, z);
        return column == null ? Integer.MIN_VALUE : column.blockId(x, y, z);
    }

    /** Blocks movement or sight (by material, not draw type). Unloaded answers solid (safe). */
    public static boolean isSolid(@Nullable World world, int x, int y, int z)
    {
        if (world == null) return true;

        int id = idAt(world, x, y, z);
        if (id == Integer.MIN_VALUE) return true;
        if (id == air()) return false;

        BlockType type = BlockType.getAssetMap() != null ? BlockType.getAssetMap().getAsset(id) : null;
        return type == null || type.getMaterial() == BlockMaterial.Solid;
    }

    @Nullable
    public static BlockColumn columnAt(@Nullable World world, int blockX, int blockZ) {
        return BlockColumn.at(world, blockX, blockZ);
    }

    // ======================== AIMING ========================
    /** {@link #raycast} when the line met nothing. */
    public static final double NO_HIT = Double.NaN;

    /**
     * The first block a ray strikes, tested against the block's own hitbox (interaction hitbox, else
     * collision, rotated; full cell when none) rather than its cell. {@code TargetUtil.getTargetBlock}
     * treats every block as a full cube, so a quarter-height grass tuft would eat swings aimed past it.
     *
     * <ul>
     * <li>Filler cells resolve to their base block: boxes are authored in base space, and the base is
     *     the position a break must name.</li>
     * <li>A box the ray starts inside (standing in tall grass) is not a hit.</li>
     * </ul>
     *
     * @param range in blocks; the direction must be normalised
     * @param out   receives the block position on a hit, untouched otherwise
     * @return distance along the ray at which the hitbox was entered, or {@link #NO_HIT}
     */
    public static double raycast(@Nullable World world, double originX, double originY, double originZ,
                                 double dirX, double dirY, double dirZ, double range, Vector3i out) {
        return raycast(world, originX, originY, originZ, dirX, dirY, dirZ, range, out, 1, null);
    }

    /**
     * The same walk continued past the stopping block, for boring (re-raying after each break cannot
     * work within a tick, since breaks are deferred). {@code out} and the return value are still the
     * first stop; later blocks go to {@code behind}, nearest first, each multi-cell block once.
     *
     * @param depth  blocks to take in all, the stopping one included; 1 is the plain ray
     * @param behind receives x, y, z per block after the first; null for none
     */
    public static double raycast(@Nullable World world, double originX, double originY, double originZ,
                                 double dirX, double dirY, double dirZ, double range, Vector3i out,
                                 int depth, @Nullable IntArrayList behind)
    {
        if (world == null || out == null || range <= 0.0) return NO_HIT;
        if (!Double.isFinite(originX) || !Double.isFinite(originY) || !Double.isFinite(originZ)) return NO_HIT;
        if (!Double.isFinite(dirX) || !Double.isFinite(dirY) || !Double.isFinite(dirZ)) return NO_HIT;
        // The engine's walk throws on a zero direction.
        if (BlockIterator.isZeroDirection(dirX, dirY, dirZ)) return NO_HIT;

        Probe probe = new Probe(world, originX, originY, originZ, dirX, dirY, dirZ, range);
        probe.wanted = behind == null ? 1 : Math.max(1, depth);
        probe.behind = probe.wanted > 1 ? behind : null;
        BlockIterator.iterate(originX, originY, originZ, dirX, dirY, dirZ, range, Blocks::step, probe);

        if (!probe.found) return NO_HIT;
        out.set(probe.hitX, probe.hitY, probe.hitZ);
        return probe.distance;
    }

    /** One cell of the walk; returns whether to continue. */
    private static boolean step(int x, int y, int z, double px, double py, double pz,
                                double qx, double qy, double qz, Probe probe)
    {
        BlockColumn column = probe.columnAt(x, z);
        // Unloaded terrain stops the line, a missing section (past the world, at any height) too.
        if (column == null) return false;

        int id = column.blockId(x, y, z);
        if (id == Integer.MIN_VALUE) return false;
        if (id == air()) return true;

        return !probe.strike(column, x, y, z, id);
    }

    /** Walk scratch: the ray, the answer, and one cached column (as the engine's {@code TargetUtil} does). */
    private static final class Probe
    {
        private final World world;
        private final double originX;
        private final double originY;
        private final double originZ;
        private final double dirX;
        private final double dirY;
        private final double dirZ;
        private final double range;

        private int chunkX = Integer.MIN_VALUE;
        private int chunkZ = Integer.MIN_VALUE;
        @Nullable
        private BlockColumn column;

        private boolean found;
        private int hitX;
        private int hitY;
        private int hitZ;
        private double distance;

        /** Blocks wanted in all, the stopping one included. */
        private int wanted = 1;

        @Nullable
        private IntArrayList behind;

        private Probe(World world, double originX, double originY, double originZ,
                      double dirX, double dirY, double dirZ, double range)
        {
            this.world = world;
            this.originX = originX;
            this.originY = originY;
            this.originZ = originZ;
            this.dirX = dirX;
            this.dirY = dirY;
            this.dirZ = dirZ;
            this.range = range;
        }

        @Nullable
        private BlockColumn columnAt(int x, int z)
        {
            int cx = x >> 5;
            int cz = z >> 5;
            if (this.column == null || cx != this.chunkX || cz != this.chunkZ)
            {
                this.chunkX = cx;
                this.chunkZ = cz;
                this.column = Blocks.columnAt(this.world, x, z);
            }
            return this.column;
        }

        /** Whether the ray meets this cell's block hitbox (recording it); returns whether to stop. */
        private boolean strike(BlockColumn column, int x, int y, int z, int id)
        {
            int rotation = 0;
            int filler = FillerBlockUtil.NO_FILLER;
            BlockSection section = column.blocks(y);
            if (section != null)
            {
                rotation = section.getRotationIndex(x, y, z);
                filler = section.getFiller(x, y, z);
            }

            // Filler cells resolve to their base block.
            int baseX = x;
            int baseY = y;
            int baseZ = z;
            if (filler != FillerBlockUtil.NO_FILLER)
            {
                baseX -= FillerBlockUtil.unpackX(filler);
                baseY -= FillerBlockUtil.unpackY(filler);
                baseZ -= FillerBlockUtil.unpackZ(filler);

                BlockColumn base = columnAt(baseX, baseZ);
                if (base == null) return false;

                BlockSection baseSection = base.blocks(baseY);
                if (baseSection != null)
                {
                    int baseId = baseSection.get(baseX, baseY, baseZ);
                    if (baseId != air()) id = baseId;
                    rotation = baseSection.getRotationIndex(baseX, baseY, baseZ);
                }
            }

            Box[] boxes = hitboxes(id, rotation);
            double best = Double.POSITIVE_INFINITY;

            if (boxes == null)
            {
                // No hitbox: the full cell.
                best = enter(baseX, baseY, baseZ, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0);
            }
            else
            {
                for (Box box : boxes)
                {
                    double t = enter(baseX, baseY, baseZ, box.min.x, box.min.y, box.min.z,
                        box.max.x, box.max.y, box.max.z);
                    if (t < best) best = t;
                }
            }

            if (!(best <= this.range)) return false;

            if (!this.found)
            {
                this.found = true;
                this.hitX = baseX;
                this.hitY = baseY;
                this.hitZ = baseZ;
                this.distance = best;
                return this.wanted <= 1;
            }

            // Another cell of an already-recorded block counts once.
            if (this.behind == null || taken(baseX, baseY, baseZ)) return false;

            this.behind.add(baseX);
            this.behind.add(baseY);
            this.behind.add(baseZ);
            return this.behind.size() / 3 + 1 >= this.wanted;
        }

        private boolean taken(int x, int y, int z)
        {
            if (this.hitX == x && this.hitY == y && this.hitZ == z) return true;
            if (this.behind == null) return false;

            for (int i = 0; i < this.behind.size(); i += 3)
            {
                if (this.behind.getInt(i) == x && this.behind.getInt(i + 1) == y
                    && this.behind.getInt(i + 2) == z) return true;
            }
            return false;
        }

        /** Entry distance into one box, or infinity (including for a box containing the origin). */
        private double enter(int x, int y, int z, double minX, double minY, double minZ,
                             double maxX, double maxY, double maxZ)
        {
            double x0 = x + minX;
            double y0 = y + minY;
            double z0 = z + minZ;
            double x1 = x + maxX;
            double y1 = y + maxY;
            double z1 = z + maxZ;

            if (this.originX >= x0 && this.originX <= x1
                && this.originY >= y0 && this.originY <= y1
                && this.originZ >= z0 && this.originZ <= z1)
                return Double.POSITIVE_INFINITY;

            double t = RaycastAABB.intersect(x0, y0, z0, x1, y1, z1,
                this.originX, this.originY, this.originZ, this.dirX, this.dirY, this.dirZ);
            return Double.isFinite(t) && t >= 0.0 ? t : Double.POSITIVE_INFINITY;
        }
    }

    /**
     * Cell-local aim boxes, or null for the whole cell: the interaction hitbox (what the client outlines)
     * else the collision hitbox, as the engine falls back.
     */
    @Nullable
    private static Box[] hitboxes(int id, int rotation)
    {
        BlockType type = BlockType.getAssetMap() != null ? BlockType.getAssetMap().getAsset(id) : null;
        if (type == null) return null;

        int index = type.getInteractionHitboxTypeIndex();
        if (index == Integer.MIN_VALUE) index = type.getHitboxTypeIndex();
        if (index < 0) return null;

        IndexedLookupTableAssetMap<String, BlockBoundingBoxes> map = BlockBoundingBoxes.getAssetMap();
        BlockBoundingBoxes hitbox = map != null ? map.getAsset(index) : null;
        if (hitbox == null) return null;

        // A palette byte; out of range would throw mid-cast.
        if (rotation < 0 || rotation >= RotationTuple.VALUES.length) rotation = 0;

        BlockBoundingBoxes.RotatedVariantBoxes variant = hitbox.get(rotation);
        if (variant == null) return null;

        Box[] boxes = variant.getDetailBoxes();
        return boxes == null || boxes.length == 0 ? null : boxes;
    }
}
