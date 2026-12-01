package me.antir.abilityframework.builtin.ability3.data;

import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.chunk.section.FluidSection;
import me.antir.abilityframework.builtin.ability3.component.resource.ChunkCache;
import org.joml.Vector3d;
import org.joml.Vector3i;

/**
 * Amanatides-Woo voxel walk over a {@link ChunkCache} snapshot — the parallel-mode
 * replacement for TargetUtil.getTargetBlock, which cannot run off the world thread.
 * Same contract for our use: the first non-air block within maxDistance along the ray,
 * or null. With {@code matchFluids} a fluid cell counts as a hit too (parity with the
 * sequential {@code TargetUtil} predicate). Chunks missing from the snapshot read as air
 * (matches "unloaded terrain can't be hit").
 */
public final class BlockSweep
{
    private static final int MIN_Y = 0;
    private static final int MAX_Y = 320;

    private BlockSweep() {}

    /** dir must be normalized and non-zero; out is overwritten on a hit. matchFluids also stops on fluid cells. */
    public static Vector3i firstSolid(ChunkCache cache, int airId, Vector3d from, Vector3d dir, double maxDistance, Vector3i out, boolean matchFluids)
    {
        int x = (int) Math.floor(from.x);
        int y = (int) Math.floor(from.y);
        int z = (int) Math.floor(from.z);

        int stepX = Double.compare(dir.x, 0.0);
        int stepY = Double.compare(dir.y, 0.0);
        int stepZ = Double.compare(dir.z, 0.0);

        double tDeltaX = stepX != 0 ? 1.0 / Math.abs(dir.x) : Double.POSITIVE_INFINITY;
        double tDeltaY = stepY != 0 ? 1.0 / Math.abs(dir.y) : Double.POSITIVE_INFINITY;
        double tDeltaZ = stepZ != 0 ? 1.0 / Math.abs(dir.z) : Double.POSITIVE_INFINITY;

        double tMaxX = stepX != 0 ? (stepX > 0 ? x + 1 - from.x : from.x - x) * tDeltaX : Double.POSITIVE_INFINITY;
        double tMaxY = stepY != 0 ? (stepY > 0 ? y + 1 - from.y : from.y - y) * tDeltaY : Double.POSITIVE_INFINITY;
        double tMaxZ = stepZ != 0 ? (stepZ > 0 ? z + 1 - from.z : from.z - z) * tDeltaZ : Double.POSITIVE_INFINITY;

        // Projectiles mostly stay inside one chunk per tick; cache the last lookup.
        long lastIndex = Long.MIN_VALUE;
        ChunkCache.Column lastColumn = null;

        double t = 0.0;
        while (t <= maxDistance)
        {
            if (y >= MIN_Y && y < MAX_Y)
            {
                long index = ChunkUtil.indexChunkFromBlock(x, z);
                if (index != lastIndex)
                {
                    lastIndex = index;
                    lastColumn = cache.column(index);
                }
                if (lastColumn != null)
                {
                    int sy = y >> 5;
                    BlockSection section = lastColumn.blocks()[sy];
                    if (section != null && section.get(x, y, z) != airId)
                        return out.set(x, y, z);

                    if (matchFluids)
                    {
                        FluidSection fluid = lastColumn.fluids()[sy];
                        if (fluid != null && fluid.getFluidId(x, y, z) != 0) return out.set(x, y, z);
                    }
                }
            }
            if (tMaxX <= tMaxY && tMaxX <= tMaxZ)
            {
                t = tMaxX;
                tMaxX += tDeltaX;
                x += stepX;
            }
            else if (tMaxY <= tMaxZ)
            {
                t = tMaxY;
                tMaxY += tDeltaY;
                y += stepY;
            }
            else
            {
                t = tMaxZ;
                tMaxZ += tDeltaZ;
                z += stepZ;
            }
        }
        return null;
    }
}
