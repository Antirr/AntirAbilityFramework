package me.antir.abilityframework.builtin.ability3.world;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;

/**
 * Cached chunk/section resolver shared by {@link BlockOps} and {@link BlockBatch}: one
 * {@link WorldChunk} (the column a write is keyed by) and one {@link BlockSection} (the read source),
 * each keyed by its coords. Exploits the offset locality of shaped iteration —
 * center-out sweeps mostly stay inside one section, so both lookups are usually a few
 * int compares. {@link Sections} is the stateless uncached variant of the same resolve.
 */
public final class BlockCursor
{
    private final World world;
    // Column cache: a handle only (the column has no block accessors); writes go to the section.
    private long cachedChunkIndex = Long.MIN_VALUE;
    private WorldChunk cachedChunk;
    // Read cache: one BlockSection keyed by its section coords (cx, cy, cz). Unpacked: in a cubic
    // world cy has no fixed range.
    private boolean sectionCached;
    private int cachedSectionX;
    private int cachedSectionY;
    private int cachedSectionZ;
    private BlockSection cachedSection;

    public BlockCursor(World world)
    {
        this.world = world;
    }

    /** The {@link WorldChunk} column containing the block, or null if unloaded. */
    public WorldChunk chunkAt(int blockX, int blockZ)
    {
        long index = ChunkUtil.indexChunkFromBlock(blockX, blockZ);
        if (index == cachedChunkIndex) return cachedChunk;
        ChunkStore chunkStore = world.getChunkStore();
        Ref<ChunkStore> ref = chunkStore.getChunkReference(index);
        WorldChunk chunk = null;
        if (ref != null && ref.isValid()) {
            chunk = chunkStore.getStore().getComponent(ref, WorldChunk.getComponentType());
        }
        cachedChunkIndex = index;
        cachedChunk = chunk;
        return chunk;
    }

    /** The {@link BlockSection} for the sub-chunk containing (x,y,z), or null if it is not loaded. */
    public BlockSection sectionAt(int x, int y, int z)
    {
        int sx = x >> 5;
        int sy = y >> 5;
        int sz = z >> 5;
        if (sectionCached && sx == cachedSectionX && sy == cachedSectionY && sz == cachedSectionZ) return cachedSection;
        BlockSection section = Sections.blockSection(world, x, y, z);
        sectionCached = true;
        cachedSectionX = sx;
        cachedSectionY = sy;
        cachedSectionZ = sz;
        cachedSection = section;
        return section;
    }

    /** The block id at world coordinates, or MIN_VALUE if the section is not loaded. */
    public int blockId(int x, int y, int z)
    {
        BlockSection section = sectionAt(x, y, z);
        return section != null ? section.get(x, y, z) : Integer.MIN_VALUE;
    }
}
