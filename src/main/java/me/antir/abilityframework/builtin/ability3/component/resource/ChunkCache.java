package me.antir.abilityframework.builtin.ability3.component.resource;

import com.hypixel.hytale.component.Resource;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.chunk.section.FluidSection;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.systems.construct.projectile.ProjectileChunkPrepSystem;

import java.util.HashMap;

/**
 * Per-world, per-tick snapshot of chunk {@link BlockSection}s (and {@link FluidSection}s, for
 * fluid-hitting projectiles) for the parallel projectile block sweep.
 *
 * <p>Engine chunk lookups hard-assert the world thread (Store.getComponent throws
 * "Assert not in thread!" from ForkJoin workers — crashed the world live), and the
 * off-thread fallbacks round-trip through the world executor, which deadlocks while the
 * world thread is joined on the parallel tick. So {@link ProjectileChunkPrepSystem}
 * resolves every chunk projectiles can reach this tick HERE, on the world thread, right
 * before the projectile system — snapshotting each column's 10 block + fluid section
 * components (the engine's current block-access path). Workers then only touch
 * {@code BlockSection.get} / {@code FluidSection.getFluidId} reads, which are lock-guarded
 * and safe to call concurrently. That is safe because block/fluid writes only happen via
 * world.execute, drained outside the entity-system phase; visibility rides the fork/join
 * happens-before edge.
 */
public class ChunkCache implements Resource<EntityStore>
{
    /** Misses (unloaded/unfetched chunk) read as this; sweep treats it as air. */
    public static final int MISSING = Integer.MIN_VALUE;

    /** Number of sections stacked in one chunk column (10 × 32 = 320 blocks tall). */
    public static final int SECTIONS_PER_COLUMN = 10;

    /** A snapshotted column: the 10 block sections + the 10 fluid sections (either entry may be null). */
    public record Column(BlockSection[] blocks, FluidSection[] fluids) {}

    private final HashMap<Long, Column> chunks = new HashMap<>();
    private long builtTick = Long.MIN_VALUE;

    public static ResourceType<EntityStore, ChunkCache> getResourceType() {
        return AbilitiesModule.chunkCacheType();
    }

    /** World thread (prep): drops the previous tick's snapshot. */
    public void beginTick(long tick)
    {
        if (builtTick != tick)
        {
            builtTick = tick;
            chunks.clear();
        }
    }

    public boolean isCached(long chunkIndex) {
        return chunks.containsKey(chunkIndex);
    }

    /** World thread (prep). Null marks "not loaded" so it is not re-resolved. */
    public void put(long chunkIndex, Column column)
    {
        chunks.put(chunkIndex, column);
    }

    /** Worker-safe after prep completes. The column's block + fluid sections, or null if not loaded. */
    public Column column(long chunkIndex) {
        return chunks.get(chunkIndex);
    }

    @Override
    public Resource<EntityStore> clone() {
        return new ChunkCache();
    }
}
