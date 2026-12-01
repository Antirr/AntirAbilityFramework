package me.antir.abilityframework.builtin.ability3.world;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.BlockOperations;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;
import com.hypixel.hytale.server.core.universe.world.chunk.heightmap.HeightmapColumn;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.chunk.section.FluidSection;
import com.hypixel.hytale.server.core.universe.world.lighting.ChunkLightingManager;
import com.hypixel.hytale.server.core.universe.world.lighting.LightCalculation;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import java.util.ArrayList;

/**
 * Bulk block writer for barrier formation/collapse: writes accumulate in parallel
 * arrays and flush as ONE deferred world task per tick, instead of one task per block
 * (a radius-25 domain writes ~16k blocks — per-block closures were a measurable part of
 * the formation/collapse hitching). Reuse within a tick; flush() resets.
 *
 * <p>Reads (id/rotation/filler snapshots) go through the per-sub-chunk {@link BlockSection}
 * ECS component — the engine's current block-access path (see {@link Sections}). Writes go
 * through {@code BlockOperations.setBlock} on each section entity; the column is only the batch key.
 */
public final class BlockBatch
{
    /** Packed prior state layout: (filler << ROTATION_BITS) | rotationIndex (0..63). */
    public static final int ROTATION_BITS = 6;
    public static final int ROTATION_MASK = 0x3F;

    private final World world;
    private final int settings;
    private final boolean deferLighting;
    private final BlockCursor cursor;
    /**
     * Permission gate for the writes accumulated here. Defaults to
     * {@link BlockGuard#unguarded()} so internal, non-ability writes (restoring what an
     * effect removed, a construct dismantling its own structure) stay unaffected; ability
     * actions attach a real guard through {@link #guardedBy}.
     */
    private BlockGuard guard = BlockGuard.unguarded();

    private final ArrayList<WorldChunk> chunks = new ArrayList<>(256);
    private final ArrayList<BlockType> types = new ArrayList<>(256);
    private int[] packed = new int[256]; // lx(5) | lz(5) | rotation(8)
    // Its own array: a cubic world has no fixed height to pack Y into.
    private int[] ys = new int[256];
    private int[] ids = new int[256];
    private int[] fillers = new int[256];
    private int count;

    // Optional fluid-cell clears (e.g. carving water/lava out of a destroyed volume), applied in the
    // SAME deferred flush as the block writes. World coords, so plain parallel arrays (allocated lazily).
    private int[] fluidX;
    private int[] fluidY;
    private int[] fluidZ;
    private int[] fluidId;
    private int[] fluidLevel;
    private int fluidCount;

    public BlockBatch(World world)
    {
        this(world, 0, false);
    }

    public BlockBatch(World world, int settings)
    {
        this(world, settings, false);
    }

    /**
     * {@code settings} is a {@link com.hypixel.hytale.server.core.universe.world.SetBlockSettings}
     * bitmask applied to every write — e.g. {@code NO_SEND_PARTICLES} to suppress the
     * per-block break/build particle notification (a per-block client packet that
     * dominates the cost of mass block edits).
     *
     * <p>{@code deferLighting} disables per-block relighting during the flush and instead
     * invalidates lighting once per touched chunk <em>section</em> afterward (the engine's own
     * bulk-edit pattern — see {@code BlockSelection}). For mass edits this collapses thousands
     * of per-block light invalidations into a handful of section invalidations.
     */
    public BlockBatch(World world, int settings, boolean deferLighting)
    {
        this.world = world;
        this.settings = settings;
        this.deferLighting = deferLighting;
        this.cursor = new BlockCursor(world);
    }

    /** The block id at world coordinates, or MIN_VALUE if the section is not loaded. */
    public int blockId(int x, int y, int z) {
        return cursor.blockId(x, y, z);
    }

    /**
     * The packed state (filler << {@link #ROTATION_BITS} | rotationIndex) at world
     * coordinates, or MIN_VALUE if the section is not loaded. Snapshot this alongside
     * {@link #blockId} so a restore is lossless — stairs/logs/etc keep their rotation.
     */
    public int blockState(int x, int y, int z)
    {
        BlockSection section = cursor.sectionAt(x, y, z);
        if (section == null) return Integer.MIN_VALUE;
        return (section.getFiller(x, y, z) << ROTATION_BITS) | (section.getRotationIndex(x, y, z) & ROTATION_MASK);
    }

    public void set(int x, int y, int z, int id, BlockType type, int rotation)
    {
        set(x, y, z, id, type, rotation, 0);
    }

    /**
     * Accumulates a fluid-cell clear at a world position, applied on the world thread in the next
     * {@link #flush()} (same deferred task as the block writes). Fluids ({@link FluidSection}) are a
     * grid separate from the solid {@link BlockSection}, so clearing them is independent of any block
     * write — this is what lets a destruction volume also carve through water/lava. No-ops on a cell
     * with no fluid or an unloaded section.
     */
    public void clearFluid(int x, int y, int z)
    {
        putFluid(x, y, z, 0, 0);
    }

    /**
     * Accumulates a fluid write (id + 0..15 level; 0/0 clears) at a world position, applied on the world
     * thread in the next {@link #flush()}. Use with a snapshot to restore a fluid a placed block displaced.
     */
    public void putFluid(int x, int y, int z, int id, int level)
    {
        if (fluidX == null)
        {
            fluidX = new int[256];
            fluidY = new int[256];
            fluidZ = new int[256];
            fluidId = new int[256];
            fluidLevel = new int[256];
        }
        else if (fluidCount == fluidX.length)
        {
            fluidX = java.util.Arrays.copyOf(fluidX, fluidX.length * 2);
            fluidY = java.util.Arrays.copyOf(fluidY, fluidY.length * 2);
            fluidZ = java.util.Arrays.copyOf(fluidZ, fluidZ.length * 2);
            fluidId = java.util.Arrays.copyOf(fluidId, fluidId.length * 2);
            fluidLevel = java.util.Arrays.copyOf(fluidLevel, fluidLevel.length * 2);
        }
        fluidX[fluidCount] = x;
        fluidY[fluidCount] = y;
        fluidZ[fluidCount] = z;
        fluidId[fluidCount] = id;
        fluidLevel[fluidCount] = level;
        fluidCount++;
    }

    /**
     * Gates every subsequent {@link #set} through {@code guard} (fluent; returns this).
     * Attach the guard BEFORE accumulating — writes already queued are not re-checked.
     */
    public BlockBatch guardedBy(BlockGuard guard)
    {
        this.guard = guard != null ? guard : BlockGuard.unguarded();
        return this;
    }

    /** The attached guard — read {@code denied()} after an operation to report what was protected. */
    public BlockGuard guard() {
        return guard;
    }

    public void set(int x, int y, int z, int id, BlockType type, int rotation, int filler)
    {
        // Writing air is a BREAK, writing anything else a PLACE — so the two WorldConfig
        // switches and any claim policy apply to the right half of a shaped edit.
        if (!guard.allows(x, y, z, id == BlockOps.airBlockId() ? BlockAction.BREAK : BlockAction.PLACE)) return;
        WorldChunk chunk = cursor.chunkAt(x, z);
        if (chunk == null) return;
        if (count == packed.length)
        {
            packed = java.util.Arrays.copyOf(packed, packed.length * 2);
            ys = java.util.Arrays.copyOf(ys, packed.length);
            ids = java.util.Arrays.copyOf(ids, packed.length);
            fillers = java.util.Arrays.copyOf(fillers, packed.length);
        }
        chunks.add(chunk);
        types.add(type);
        packed[count] = (x & 31) | ((z & 31) << 5) | ((rotation & 0xFF) << 10);
        ys[count] = y;
        ids[count] = id;
        fillers[count] = filler;
        count++;
    }

    /** Queues every accumulated write (blocks + fluid clears) as one world-thread task and resets the batch. */
    public void flush()
    {
        if (count == 0 && fluidCount == 0) return;
        WorldChunk[] flushChunks = chunks.toArray(new WorldChunk[0]);
        BlockType[] flushTypes = types.toArray(new BlockType[0]);
        int[] flushPacked = java.util.Arrays.copyOf(packed, count);
        int[] flushYs = java.util.Arrays.copyOf(ys, count);
        int[] flushIds = java.util.Arrays.copyOf(ids, count);
        int[] flushFillers = java.util.Arrays.copyOf(fillers, count);
        int[] flushFluidX = fluidCount > 0 ? java.util.Arrays.copyOf(fluidX, fluidCount) : null;
        int[] flushFluidY = fluidCount > 0 ? java.util.Arrays.copyOf(fluidY, fluidCount) : null;
        int[] flushFluidZ = fluidCount > 0 ? java.util.Arrays.copyOf(fluidZ, fluidCount) : null;
        int[] flushFluidId = fluidCount > 0 ? java.util.Arrays.copyOf(fluidId, fluidCount) : null;
        int[] flushFluidLevel = fluidCount > 0 ? java.util.Arrays.copyOf(fluidLevel, fluidCount) : null;
        int flushSettings = settings;
        boolean flushDeferLighting = deferLighting && count > 0;
        world.execute(() -> {
            // All on the world thread in one task: toggle, write, relight — nothing else
            // observes the disabled state, so per-block relight is safely skipped and
            // replaced by one ranged invalidate per touched chunk COLUMN.
            //
            // One plan per touched chunk column, built for every flush rather than only a deferred
            // one. Both things this flush owes the world afterwards — dropping stale cached section
            // packets, and relighting what moved — are per section and per column, so folding them
            // here is what keeps them off the per-block path.
            ChunkStore chunkStore = world.getChunkStore();
            Long2ObjectOpenHashMap<Relight> plans = new Long2ObjectOpenHashMap<>();
            // The plan each write belongs to, so the write loop reuses its cached section refs.
            Relight[] owners = new Relight[flushPacked.length];
            long cursorIndex = Long.MIN_VALUE;
            Relight cursor = null;
            for (int i = 0; i < flushPacked.length; i++)
            {
                WorldChunk chunk = flushChunks[i];
                int p = flushPacked[i];
                long index = chunk.getIndex();
                if (cursor == null || index != cursorIndex)
                {
                    cursor = plans.get(index);
                    if (cursor == null)
                    {
                        cursor = new Relight(chunkStore, chunk);
                        plans.put(index, cursor);
                        // The 03-09-2026 build retired WorldChunk.setLightingUpdatesEnabled with no
                        // replacement, so the batch can no longer suppress the engine's per-block
                        // relight while it writes. The ranged invalidation below is what actually
                        // produces the correct lighting either way; losing the bracket costs
                        // throughput on a large batch and nothing in correctness.
                    }
                    cursorIndex = index;
                }
                owners[i] = cursor;
                cursor.touch(flushYs[i]);
                if (!flushDeferLighting) continue;

                // The engine's per-block invalidation spans min..max of (the block's own
                // section, the column's old height section, its new height section) — union
                // the same range so a write that moves a column's height still relights
                // everything the sky-light change reaches. Pre-write heights go in here,
                // post-write heights below.
                cursor.fold(flushYs[i]);
                cursor.foldHeight(cursor.height(p & 31, (p >>> 5) & 31));
            }
            for (int i = 0; i < flushPacked.length; i++)
            {
                int p = flushPacked[i];
                Relight owner = owners[i];
                int y = flushYs[i];
                // Through the section, in WORLD coordinates: the column's setBlock is gone, and the
                // light invalidation derives its chunk from the coordinates it is handed.
                Ref<ChunkStore> section = owner.section(y);
                if (section == null) continue;
                BlockOperations.setBlock(chunkStore, section,
                    (owner.chunk.getX() << 5) | (p & 31), y, (owner.chunk.getZ() << 5) | ((p >>> 5) & 31),
                    flushIds[i], flushTypes[i], (p >>> 10) & 0xFF, flushFillers[i], flushSettings);
            }
            if (flushDeferLighting)
            {
                for (int i = 0; i < flushPacked.length; i++)
                {
                    int p = flushPacked[i];
                    owners[i].foldHeight(owners[i].height(p & 31, (p >>> 5) & 31));
                }
            }
            ChunkLightingManager lighting = world.getChunkLighting();
            LightCalculation calculation = lighting != null ? lighting.getLightCalculation() : null;
            for (Relight plan : plans.values())
            {
                // A batch this size is exactly what the engine's bulk replication path is for, and
                // that path is the broken one: at 1024 changed positions in one section it stops
                // sending deltas and re-sends a CACHED SetChunk that BlockOperations.setBlock never
                // invalidates, so the client redraws the terrain as it was and the server's version
                // is unreachable afterwards. Dropping the cache here is what makes the resend honest.
                plan.invalidate();
                if (!flushDeferLighting || calculation == null) continue;

                // Clamped to what the column has loaded (any height), as the engine's own
                // per-block invalidation does.
                int from = Math.max(plan.minSection, plan.lowestSection);
                int to = Math.min(plan.maxSection, plan.highestSection);
                // Asked as a RANGE rather than once per section. Every invalidation walks the 3x3
                // chunk neighbourhood and queues each section it finds there for a full flood
                // re-light, so a three-section span costs one walk this way and three the other —
                // and a construct that carves twenty times a second was paying that difference
                // twenty times a second.
                if (from <= to)
                    calculation.invalidateLightInChunkSections(chunkStore, plan.chunk.getX(), plan.chunk.getZ(), from, to + 1);
            }
            if (flushFluidX != null)
            {
                // Write each fluid cell (id/level, 0/0 = clear); FluidSection tracks the change so the
                // engine re-syncs SetFluids to clients. Independent of the block writes above.
                for (int i = 0; i < flushFluidX.length; i++)
                {
                    FluidSection fluid = Sections.fluidSection(world, flushFluidX[i], flushFluidY[i], flushFluidZ[i]);
                    if (fluid != null) fluid.setFluid(flushFluidX[i], flushFluidY[i], flushFluidZ[i], flushFluidId[i], (byte) flushFluidLevel[i]);
                }
            }
        });
        chunks.clear();
        types.clear();
        count = 0;
        fluidCount = 0;
    }

    /**
     * One touched chunk column plus the inclusive span of sub-chunk sections the flush
     * dirtied in it. Relighting that span instead of the whole column is what the engine's
     * section-granular {@code invalidateLightInChunkSection} buys — a domain shell that
     * only spans two sections no longer flood-fills every section of the column.
     */
    private static final class Relight
    {
        private final ChunkStore chunkStore;
        private final WorldChunk chunk;
        /** Null when the column has none (or already unloaded); heights then read as empty. */
        private final HeightmapColumn heights;
        /**
         * Section entities of this column by section Y, resolved once per flush (the lookup is a locked
         * grid read). A map, not an array: a cubic world has no fixed section range.
         */
        private final Int2ObjectOpenHashMap<Ref<ChunkStore>> refs = new Int2ObjectOpenHashMap<>(8);
        /** The column's loaded section-Y range at flush time; lowest above highest when none are loaded. */
        private final int lowestSection;
        private final int highestSection;
        private int minSection = Integer.MAX_VALUE;
        private int maxSection = Integer.MIN_VALUE;
        /** The sections this flush actually WROTE into, by section Y. */
        private final IntOpenHashSet sections = new IntOpenHashSet(8);

        Relight(ChunkStore chunkStore, WorldChunk chunk)
        {
            this.chunkStore = chunkStore;
            this.chunk = chunk;
            Ref<ChunkStore> column = chunkStore.getChunkReference(chunk.getIndex());
            this.heights = column != null && column.isValid() ? chunkStore.getStore().getComponent(column, HeightmapColumn.getComponentType()) : null;
            this.lowestSection = chunkStore.lowestLoadedSectionBelow(chunk.getX(), chunk.getZ(), Integer.MAX_VALUE);
            this.highestSection = chunkStore.highestLoadedSectionAbove(chunk.getX(), chunk.getZ(), Integer.MIN_VALUE);
        }

        /** The section entity holding block Y {@code y}, or null if it is not loaded. */
        Ref<ChunkStore> section(int y)
        {
            int index = y >> 5;
            if (index < this.lowestSection || index > this.highestSection) return null;
            Ref<ChunkStore> ref = this.refs.get(index);
            if (ref == null || !ref.isValid())
            {
                ref = Sections.sectionRef(this.chunkStore, this.chunk.getX() << 5, y, this.chunk.getZ() << 5);
                this.refs.put(index, ref);
            }
            return ref;
        }

        /** The column's surface height at chunk-local (lx, lz); {@code Integer.MIN_VALUE} when unknown or empty. */
        int height(int lx, int lz) {
            return this.heights != null ? this.heights.getHeight(lx, lz) : Integer.MIN_VALUE;
        }

        /** Marks the section containing block Y {@code y} as holding a stale cached packet. */
        void touch(int y) {
            this.sections.add(y >> 5);
        }

        /**
         * Drops the cached chunk packet of every section this flush wrote into.
         *
         * <p>Once per section rather than once per write. The invalidation itself is a field store,
         * but reaching it is not: it costs a section lookup plus a component read every time, and a
         * carve writing hundreds of blocks a beat pays that for the same handful of sections over and
         * over.
         */
        void invalidate()
        {
            IntIterator it = this.sections.iterator();
            while (it.hasNext())
            {
                Ref<ChunkStore> ref = section(it.nextInt() << 5);
                if (ref == null) continue;
                BlockSection block = this.chunkStore.getStore().getComponent(ref, BlockSection.getComponentType());
                if (block != null) block.invalidate();
            }
        }

        /** Folds the section containing block Y {@code y} into the span. */
        void fold(int y)
        {
            int section = y >> 5;
            if (section < minSection) minSection = section;
            if (section > maxSection) maxSection = section;
        }

        /**
         * Folds a heightmap value. An empty column reports {@code Integer.MIN_VALUE}; like the engine,
         * its sky light then starts at the lowest loaded section, at any height.
         */
        void foldHeight(int height)
        {
            if (height != Integer.MIN_VALUE) fold(height);
            else if (this.lowestSection <= this.highestSection) fold(this.lowestSection << 5);
        }
    }

}
