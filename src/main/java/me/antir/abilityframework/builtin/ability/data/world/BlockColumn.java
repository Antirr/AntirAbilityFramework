package me.antir.abilityframework.builtin.ability.data.world;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.modules.block.BlockModule;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.heightmap.HeightmapColumn;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.chunk.section.ChunkSection;
import com.hypixel.hytale.server.core.universe.world.chunk.section.FluidSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;

import javax.annotation.Nullable;

/**
 * One loaded chunk column, read through its section entities
 * ({@code ChunkStore.getChunkSectionReferenceAtBlock}) and their components; the column reference is
 * used only for the heightmap. The engine deleted the column block accessors ({@code World},
 * {@code WorldChunk}, {@code BlockChunk}, {@code IChunkAccessorSync}); block entities come from
 * {@code BlockModule.getBlockEntity}.
 *
 * <ul>
 * <li>No fixed height. A cubic world loads sections at any section Y, negative included, so the only
 *     bound is which sections this column has loaded. The range is read once per handle
 *     ({@link #lowestY}..{@link #highestY}); a Y outside it reads as not loaded without a lookup.</li>
 * <li>The section lookup is a locked grid read, so sections are cached per handle; a cached reference is
 *     re-validated before every use and re-resolved if it reloaded.</li>
 * <li>World thread only; not shareable between threads, and short-lived: a section that loads outside
 *     the range after the handle was made is not seen by it.</li>
 * </ul>
 */
public final class BlockColumn
{
    /** Sections cached in arrays, counted up from the lowest loaded one; taller columns still answer, uncached. */
    private static final int CACHED_SECTIONS = 16;

    private final World world;
    private final ChunkStore chunks;
    private final Ref<ChunkStore> ref;
    private final int chunkX;
    private final int chunkZ;
    /** Loaded section-Y range at creation; {@code lowestSection > highestSection} when none are loaded. */
    private final int lowestSection;
    private final int highestSection;

    @SuppressWarnings("unchecked")
    private final Ref<ChunkStore>[] sections = (Ref<ChunkStore>[]) new Ref<?>[CACHED_SECTIONS];
    private final BlockSection[] blocks = new BlockSection[CACHED_SECTIONS];

    private BlockColumn(World world, ChunkStore chunks, Ref<ChunkStore> ref, int chunkX, int chunkZ)
    {
        this.world = world;
        this.chunks = chunks;
        this.ref = ref;
        this.chunkX = chunkX;
        this.chunkZ = chunkZ;
        // An empty column answers MAX_VALUE / MIN_VALUE: the empty range.
        this.lowestSection = chunks.lowestLoadedSectionBelow(chunkX, chunkZ, Integer.MAX_VALUE);
        this.highestSection = chunks.highestLoadedSectionAbove(chunkX, chunkZ, Integer.MIN_VALUE);
    }

    /** The loaded column containing a block, or null. */
    @Nullable
    public static BlockColumn at(@Nullable World world, int blockX, int blockZ)
    {
        if (world == null) return null;

        ChunkStore chunks = world.getChunkStore();
        if (chunks == null) return null;

        Ref<ChunkStore> ref = chunks.getChunkReference(ChunkUtil.indexChunkFromBlock(blockX, blockZ));
        if (ref == null || !ref.isValid()) return null;

        return new BlockColumn(world, chunks, ref, ChunkUtil.chunkCoordinate(blockX), ChunkUtil.chunkCoordinate(blockZ));
    }

    public World world() {
        return this.world;
    }

    public ChunkStore chunks() {
        return this.chunks;
    }

    public Store<ChunkStore> store() {
        return this.chunks.getStore();
    }

    public int chunkX() {
        return this.chunkX;
    }

    public int chunkZ() {
        return this.chunkZ;
    }

    public boolean contains(int blockX, int blockZ) {
        return ChunkUtil.chunkCoordinate(blockX) == this.chunkX && ChunkUtil.chunkCoordinate(blockZ) == this.chunkZ;
    }

    // ======================== HEIGHT ========================
    /** Bottom block Y of the lowest loaded section; above {@link #highestY} when none are loaded. */
    public int lowestY() {
        return this.lowestSection > this.highestSection ? Integer.MAX_VALUE : this.lowestSection << 5;
    }

    /** Top block Y of the highest loaded section; below {@link #lowestY} when none are loaded. */
    public int highestY() {
        return this.lowestSection > this.highestSection ? Integer.MIN_VALUE : (this.highestSection << 5) + 31;
    }

    /** Whether {@code y} falls in a loaded section's range (a gap inside it can still read null). */
    public boolean holds(int y)
    {
        int section = ChunkUtil.chunkCoordinate(y);
        return section >= this.lowestSection && section <= this.highestSection;
    }

    // ======================== SECTIONS ========================
    /** Null when not loaded. */
    @Nullable
    public Ref<ChunkStore> section(int y)
    {
        if (!this.ref.isValid() || !holds(y)) return null;

        int index = cacheIndex(y);
        if (index < 0) return resolve(y);

        Ref<ChunkStore> cached = this.sections[index];
        if (cached != null && cached.isValid()) return cached;

        Ref<ChunkStore> fresh = resolve(y);
        this.sections[index] = fresh;
        this.blocks[index] = null;
        return fresh;
    }

    @Nullable
    public <T extends Component<ChunkStore>> T component(int y, @Nullable ComponentType<ChunkStore, T> type)
    {
        if (type == null) return null;

        Ref<ChunkStore> section = section(y);
        return section == null ? null : this.chunks.getStore().getComponent(section, type);
    }

    /** The section's block palette, cached (every read wants it). */
    @Nullable
    public BlockSection blocks(int y)
    {
        Ref<ChunkStore> section = section(y);
        if (section == null) return null;

        int index = cacheIndex(y);
        if (index < 0) return this.chunks.getStore().getComponent(section, BlockSection.getComponentType());

        BlockSection palette = this.blocks[index];
        if (palette == null)
        {
            palette = this.chunks.getStore().getComponent(section, BlockSection.getComponentType());
            this.blocks[index] = palette;
        }
        return palette;
    }

    @Nullable
    public FluidSection fluids(int y) {
        return component(y, FluidSection.getComponentType());
    }

    @Nullable
    public ChunkSection meta(int y) {
        return component(y, ChunkSection.getComponentType());
    }

    @Nullable
    public HeightmapColumn heights() {
        return this.ref.isValid() ? this.chunks.getStore().getComponent(this.ref, HeightmapColumn.getComponentType()) : null;
    }

    /** The cache slot for {@code y}'s section, or -1 when it is past the cached window. */
    private int cacheIndex(int y)
    {
        int index = ChunkUtil.chunkCoordinate(y) - this.lowestSection;
        return index >= 0 && index < CACHED_SECTIONS ? index : -1;
    }

    @Nullable
    private Ref<ChunkStore> resolve(int y)
    {
        Ref<ChunkStore> section = this.chunks.getChunkSectionReferenceAtBlock(this.chunkX << 5, y, this.chunkZ << 5);
        return section != null && section.isValid() ? section : null;
    }

    // ======================== CELL READS ========================
    // World coordinates; sections mask them themselves.
    /** {@link Integer#MIN_VALUE} when the section is not loaded. */
    public int blockId(int x, int y, int z)
    {
        BlockSection section = blocks(y);
        return section == null ? Integer.MIN_VALUE : section.get(x, y, z);
    }

    /** Reads an unloaded section as air. */
    public int blockIdOrAir(int x, int y, int z)
    {
        BlockSection section = blocks(y);
        return section == null ? Blocks.air() : section.get(x, y, z);
    }

    public int rotation(int x, int y, int z)
    {
        BlockSection section = blocks(y);
        return section == null ? 0 : section.getRotationIndex(x, y, z);
    }

    /** Whether a position carries a live block component entity (a chest, anything with state). */
    public boolean hasBlockEntity(int x, int y, int z)
    {
        Ref<ChunkStore> section = section(y);
        return section != null && BlockModule.getBlockEntity(this.chunks.getStore(), section, x, y, z) != null;
    }
}
