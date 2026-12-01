package me.antir.abilityframework.builtin.ability3.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.SetBlockSettings;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.section.FluidSection;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import me.antir.abilityframework.builtin.ability3.component.Marker.WaterWalk;
import me.antir.abilityframework.builtin.ability3.world.BlockBatch;
import me.antir.abilityframework.builtin.ability3.world.BlockOps;
import me.antir.abilityframework.builtin.ability3.world.Sections;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.util.logging.Level;

/**
 * PROTOTYPE driver for {@link WaterWalk}: keeps a small run of "fake fluid" solid blocks
 * ({@code surfaceBlock}) at the water surface UNDER and just AHEAD of the feet, so the entity always
 * lands on a solid it can walk on — real WALK physics + walk animation, not swimming.
 *
 * <p>Placement is PREDICTIVE: reactively solidifying the current cell placed the block a tick late in the
 * cell you were already entering, so collision shoved you back out. Instead we solidify the cell under the
 * feet plus the cells along the imminent path (position + actual movement × a lookahead window, so it scales
 * with movement speed), and vertically we search a few blocks down so the surface is ready before you land.
 * The real fluid in each occupied cell is cleared while our block sits there (so the feet never read as
 * submerged) and restored the instant the block is vacated; the water is otherwise untouched.
 */
public final class WaterWalkSystem extends EntityTickingSystem<EntityStore>
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    private static final int WORLD_TOP = 320;
    private static final int SETTINGS = SetBlockSettings.NO_SEND_PARTICLES;
    /** How far below the feet to search for the surface — covers standing on it and pre-placing before a landing. */
    private static final int MAX_DROP = 4;
    /** Seconds of movement to look ahead when pre-placing (the block is ready before you cross into the cell). */
    private static final double LOOKAHEAD_SECONDS = 0.35;
    /** Clamp on how far ahead to pre-place, so a fling doesn't paint a long trail. */
    private static final double MAX_LOOKAHEAD = 3.0;
    /** Path sampling granularity (blocks) when rasterising the lookahead segment. */
    private static final double SAMPLE_STEP = 0.25;

    @Nonnull
    @Override
    public Query<EntityStore> getQuery() {
        return Query.and(WaterWalk.getComponentType());
    }

    @Override
    public void tick(float dt, int index, @Nonnull ArchetypeChunk<EntityStore> chunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        WaterWalk ww = chunk.getComponent(index, WaterWalk.getComponentType());
        if (ww == null) return;
        Ref<EntityStore> self = chunk.getReferenceTo(index);
        World world = store.getExternalData().getWorld();

        ww.secondsRemaining -= dt;
        if (ww.secondsRemaining <= 0.0f) { restoreAll(world, ww); commandBuffer.tryRemoveComponent(self, WaterWalk.getComponentType()); return; }

        TransformComponent transform = store.getComponent(self, TransformComponent.getComponentType());
        if (transform == null) { restoreAll(world, ww); commandBuffer.tryRemoveComponent(self, WaterWalk.getComponentType()); return; }

        Vector3d pos = transform.getPosition();
        int bx = (int) Math.floor(pos.x);
        int bz = (int) Math.floor(pos.z);
        int feetY = (int) Math.floor(pos.y);

        // Surface cell under the feet (also finds it a few blocks down so we can pre-place before landing).
        int surfaceCellY = findSurface(world, bx, feetY, bz, ww.surfaceBlockId);
        if (surfaceCellY < 0)
        {
            if (!ww.placed.isEmpty()) restoreAll(world, ww);
            ww.debugLogged = false;
            ww.hasLast = false;
            return;
        }

        // Actual per-tick movement (client-authoritative), used to look ahead. Scales the run with speed.
        double vx = ww.hasLast && dt > 0.0f ? (pos.x - ww.lastX) / dt : 0.0;
        double vz = ww.hasLast && dt > 0.0f ? (pos.z - ww.lastZ) / dt : 0.0;
        ww.lastX = pos.x; ww.lastZ = pos.z; ww.hasLast = true;

        double aheadX = vx * LOOKAHEAD_SECONDS;
        double aheadZ = vz * LOOKAHEAD_SECONDS;
        double aheadLen = Math.sqrt(aheadX * aheadX + aheadZ * aheadZ);
        if (aheadLen > MAX_LOOKAHEAD) { double s = MAX_LOOKAHEAD / aheadLen; aheadX *= s; aheadZ *= s; aheadLen = MAX_LOOKAHEAD; }

        // Desired = the feet cell plus every surface cell along the imminent path (flat-water surface Y).
        LongOpenHashSet desired = new LongOpenHashSet(8);
        considerColumn(world, bx, surfaceCellY, bz, ww.surfaceBlockId, desired);
        int steps = (int) Math.ceil(aheadLen / SAMPLE_STEP);
        for (int i = 1; i <= steps; i++)
        {
            double t = (double) i / steps;
            int cx = (int) Math.floor(pos.x + aheadX * t);
            int cz = (int) Math.floor(pos.z + aheadZ * t);
            considerColumn(world, cx, surfaceCellY, cz, ww.surfaceBlockId, desired);
        }

        BlockBatch batch = new BlockBatch(world, SETTINGS);
        boolean changed = false;
        int airId = BlockOps.airBlockId();
        BlockType airType = BlockType.getAssetMap().getAsset(airId);

        // Restore cells we've moved past.
        for (long cell : ww.placed.toLongArray())
        {
            if (!desired.contains(cell)) { restoreCell(batch, ww, cell, airId, airType); changed = true; }
        }
        // Lay (and clear the fluid under) newly-desired cells.
        for (long cell : desired)
        {
            if (ww.placed.add(cell))
            {
                int cx = ux(cell), cy = uy(cell), cz = uz(cell);
                ww.placedFluid.put(cell, (fluidIdAt(world, cx, cy, cz) << 4) | (fluidLevelAt(world, cx, cy, cz) & 0xF));
                batch.set(cx, cy, cz, ww.surfaceBlockId, ww.surfaceType, 0);
                batch.clearFluid(cx, cy, cz);
                changed = true;
            }
        }
        if (changed) batch.flush();

        if (!ww.debugLogged)
        {
            ww.debugLogged = true;
            LOGGER.at(Level.INFO).log("[WaterWalk] active: feet=(%d,%d,%d) surfaceY=%d ahead=%.2f cells=%d",
                bx, feetY, bz, surfaceCellY, aheadLen, ww.placed.size());
        }
    }

    /** Adds (cx, surfaceY, cz) to {@code desired} if that column is walkable-water we may occupy. */
    private static void considerColumn(World world, int cx, int surfaceCellY, int cz, int ourBlock, LongOpenHashSet desired)
    {
        int here = Sections.blockId(world, cx, surfaceCellY, cz);
        if (here == ourBlock) { desired.add(pack(cx, surfaceCellY, cz)); return; }   // already ours (fluid cleared)
        if (here == 0 && fluidIdAt(world, cx, surfaceCellY, cz) != 0) desired.add(pack(cx, surfaceCellY, cz)); // fresh water surface
    }

    /** Topmost surface cell at/below the feet (fluid OR our own placed block), within {@link #MAX_DROP}; -1 if none. */
    private static int findSurface(World world, int x, int feetY, int z, int ourBlock)
    {
        int found = -1;
        for (int y = feetY; y >= feetY - MAX_DROP && y >= 0; y--)
        {
            if (isSurface(world, x, y, z, ourBlock)) { found = y; break; }
        }
        if (found < 0) return -1;
        while (found + 1 < WORLD_TOP && isSurface(world, x, found + 1, z, ourBlock)) found++;
        return found;
    }

    private static boolean isSurface(World world, int x, int y, int z, int ourBlock)
    {
        if (fluidIdAt(world, x, y, z) != 0) return true;
        return Sections.blockId(world, x, y, z) == ourBlock;
    }

    /** Restores one placed cell: block → air, and re-apply the fluid it displaced. */
    private static void restoreCell(BlockBatch batch, WaterWalk ww, long cell, int airId, BlockType airType)
    {
        batch.set(ux(cell), uy(cell), uz(cell), airId, airType, 0);
        int packedFluid = ww.placedFluid.remove(cell);
        if (packedFluid != 0) batch.putFluid(ux(cell), uy(cell), uz(cell), packedFluid >> 4, packedFluid & 0xF);
        ww.placed.remove(cell);
    }

    /** Restores every placed cell (block → air, fluid back) and clears the tracking. */
    private static void restoreAll(World world, WaterWalk ww)
    {
        if (ww.placed.isEmpty()) return;
        int airId = BlockOps.airBlockId();
        BlockType airType = BlockType.getAssetMap().getAsset(airId);
        BlockBatch batch = new BlockBatch(world, SETTINGS);
        for (long cell : ww.placed.toLongArray()) restoreCell(batch, ww, cell, airId, airType);
        batch.flush();
    }

    private static int fluidIdAt(World world, int x, int y, int z)
    {
        FluidSection section = Sections.fluidSection(world, x, y, z);
        return section != null ? section.getFluidId(x, y, z) : 0;
    }

    private static int fluidLevelAt(World world, int x, int y, int z)
    {
        FluidSection section = Sections.fluidSection(world, x, y, z);
        return section != null ? (section.getFluidLevel(x, y, z) & 0xF) : 0;
    }

    // ---- cell packing: x,z as 26-bit signed, y as 12-bit unsigned (0..319) ----
    private static long pack(int x, int y, int z)
    {
        return ((long) x & 0x3FFFFFFL) << 38 | ((long) z & 0x3FFFFFFL) << 12 | ((long) y & 0xFFFL);
    }

    private static int ux(long p) { return (int) (p >> 38); }
    private static int uz(long p) { return (int) (p << 26 >> 38); }
    private static int uy(long p) { return (int) (p & 0xFFFL); }
}
