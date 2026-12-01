package me.antir.abilityframework.builtin.ability3.world;

import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;

/**
 * Chunk/section-cached block access for shaped block ops. Reads go through the per-sub-chunk
 * {@link BlockSection} ECS component (the engine's current block-access path — see {@link Sections});
 * one cached section exploits offset locality (center-out iteration mostly stays in one section).
 * Writes go through {@link Sections#write} ({@code BlockOperations.setBlock} on the section)
 * — the path that drives lighting/physics/particles/filler — deferred through {@code world.execute}
 * like the engine's own block-mutating systems.
 */
public final class BlockOps
{
    private static volatile int airId = Integer.MIN_VALUE;

    private final World world;
    private final BlockCursor cursor;
    /**
     * Permission gate for writes made through this instance. Defaults to
     * {@link BlockGuard#unguarded()} so internal, non-ability writes (a construct restoring
     * the blocks it replaced) stay unaffected; ability actions attach one via {@link #guardedBy}.
     */
    private BlockGuard guard = BlockGuard.unguarded();

    public BlockOps(World world)
    {
        this.world = world;
        this.cursor = new BlockCursor(world);
    }

    /** Gates every subsequent {@link #setBlock} through {@code guard} (fluent; returns this). */
    public BlockOps guardedBy(BlockGuard guard)
    {
        this.guard = guard != null ? guard : BlockGuard.unguarded();
        return this;
    }

    /** The attached guard — read {@code denied()} after an operation to report what was protected. */
    public BlockGuard guard() {
        return guard;
    }

    public static int airBlockId()
    {
        int id = airId;
        if (id == Integer.MIN_VALUE) {
            id = BlockType.getAssetMap().getIndex(BlockType.EMPTY_KEY);
            airId = id;
        }
        return id;
    }

    public WorldChunk chunkAt(int blockX, int blockZ) {
        return cursor.chunkAt(blockX, blockZ);
    }

    /** The block id at world coordinates, or MIN_VALUE if the section is not loaded. */
    public int blockId(int x, int y, int z) {
        return cursor.blockId(x, y, z);
    }

    /** The stored rotation index (RotationTuple) of the block at world coordinates, or 0 if unloaded. */
    public int rotationIndex(int x, int y, int z)
    {
        BlockSection section = cursor.sectionAt(x, y, z);
        return section != null ? section.getRotationIndex(x, y, z) : 0;
    }

    /** Queues a block write on the world thread (engine-idiomatic deferred mutation). */
    public void setBlock(int x, int y, int z, int id, BlockType type, int settings)
    {
        setBlock(x, y, z, id, type, 0, 0, settings);
    }

    /** Full form carrying the block rotation/filler (prefab pastes preserve both). */
    public void setBlock(int x, int y, int z, int id, BlockType type, int rotation, int filler, int settings)
    {
        // Writing air is a BREAK, writing anything else a PLACE (see BlockBatch.set).
        if (!guard.allows(x, y, z, id == airBlockId() ? BlockAction.BREAK : BlockAction.PLACE)) return;
        if (chunkAt(x, z) != null) {
            // World coordinates: the section re-resolves on the world thread, so a section that
            // unloaded in between is a quiet no-op, as an unloaded column always was.
            world.execute(() -> Sections.write(world.getChunkStore(), x, y, z, id, type, rotation, filler, settings));
        }
    }
}
