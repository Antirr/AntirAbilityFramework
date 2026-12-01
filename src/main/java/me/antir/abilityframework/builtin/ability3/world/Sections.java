package me.antir.abilityframework.builtin.ability3.world;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.BlockOperations;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.chunk.section.FluidSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;

import javax.annotation.Nullable;

/**
 * Section-based block reads: resolves the per-sub-chunk {@link BlockSection} / {@link FluidSection}
 * ECS components directly through {@link ChunkStore#getChunkSectionReferenceAtBlock}, the engine's
 * block-access path now that the {@code WorldChunk} / {@code BlockChunk} / {@code IChunkAccessorSync}
 * block accessors are deleted. All coordinates are world coordinates — {@link BlockSection}
 * masks them to its 32³ cell internally, so callers never mask.
 *
 * <p>No fixed world height: a cubic world loads sections at any section Y, negative included, so a Y is
 * readable exactly when its section is loaded. {@link #belowWorld} / {@link #aboveWorld} tell the floor
 * and the sky (past a column's loaded sections) apart from a gap.
 *
 * <p>Block <em>writes</em> go through {@link #write}, i.e. {@code BlockOperations.setBlock} on the
 * section (the path that drives lighting/physics/particles/filler); a raw {@link BlockSection#set}
 * would skip all of that. Every method no-ops safely (null / air) where there is no loaded section.
 * Must be called on the owning world's thread.
 */
public final class Sections
{
    private Sections()
    {
    }

    /** The section entity containing (x,y,z), or null if it is not loaded. */
    @Nullable
    public static Ref<ChunkStore> sectionRef(ChunkStore chunkStore, int x, int y, int z)
    {
        Ref<ChunkStore> ref = chunkStore.getChunkSectionReferenceAtBlock(x, y, z);
        return ref != null && ref.isValid() ? ref : null;
    }

    /**
     * Writes one block through its section. World coordinates, not chunk-local: the light invalidation
     * derives its chunk from them. Resolves the section per call; a bulk writer should hold the ref per
     * section and call {@code BlockOperations.setBlock} itself (see {@link BlockBatch#flush}).
     *
     * @return whether the palette actually changed (false on an unloaded section)
     */
    public static boolean write(ChunkStore chunkStore, int x, int y, int z, int id, BlockType type,
                                int rotation, int filler, int settings)
    {
        Ref<ChunkStore> section = sectionRef(chunkStore, x, y, z);
        return section != null && BlockOperations.setBlock(chunkStore, section, x, y, z, id, type, rotation, filler, settings);
    }

    /** The {@link BlockSection} for the sub-chunk containing (x,y,z), or null if it is not loaded. */
    @Nullable
    public static BlockSection blockSection(World world, int x, int y, int z)
    {
        ChunkStore chunkStore = world.getChunkStore();
        Ref<ChunkStore> ref = sectionRef(chunkStore, x, y, z);
        return ref == null ? null : chunkStore.getStore().getComponent(ref, BlockSection.getComponentType());
    }

    /** The {@link FluidSection} for the sub-chunk containing (x,y,z), or null if it is not loaded. */
    @Nullable
    public static FluidSection fluidSection(World world, int x, int y, int z)
    {
        ChunkStore chunkStore = world.getChunkStore();
        Ref<ChunkStore> ref = sectionRef(chunkStore, x, y, z);
        return ref == null ? null : chunkStore.getStore().getComponent(ref, FluidSection.getComponentType());
    }

    /** Block id at a world position (0 / air if its section is not loaded). */
    public static int blockId(World world, int x, int y, int z)
    {
        BlockSection section = blockSection(world, x, y, z);
        return section != null ? section.get(x, y, z) : 0;
    }

    /** The {@link BlockType} at a world position, or null if its section is not loaded. */
    @Nullable
    public static BlockType blockType(World world, int x, int y, int z)
    {
        BlockSection section = blockSection(world, x, y, z);
        return section != null ? BlockType.getAssetMap().getAsset(section.get(x, y, z)) : null;
    }

    // ======================== WORLD EDGES ========================
    /** Under every loaded section of a loaded column: the world's floor. False for an unloaded column. */
    public static boolean belowWorld(World world, int x, int y, int z)
    {
        int lowest = world.getChunkStore().lowestLoadedSectionBelow(
            ChunkUtil.chunkCoordinate(x), ChunkUtil.chunkCoordinate(z), Integer.MAX_VALUE);
        return lowest != Integer.MAX_VALUE && ChunkUtil.chunkCoordinate(y) < lowest;
    }

    /** Over every loaded section of a loaded column: open sky. False for an unloaded column. */
    public static boolean aboveWorld(World world, int x, int y, int z)
    {
        int highest = world.getChunkStore().highestLoadedSectionAbove(
            ChunkUtil.chunkCoordinate(x), ChunkUtil.chunkCoordinate(z), Integer.MIN_VALUE);
        return highest != Integer.MIN_VALUE && ChunkUtil.chunkCoordinate(y) > highest;
    }
}
