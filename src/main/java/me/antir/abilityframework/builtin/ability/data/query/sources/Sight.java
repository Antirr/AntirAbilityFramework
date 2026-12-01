package me.antir.abilityframework.builtin.ability.data.query.sources;

import com.hypixel.hytale.server.core.universe.world.World;
import me.antir.abilityframework.builtin.ability.data.world.Blocks;

import javax.annotation.Nullable;

/**
 * Whether one point can see another through terrain: the default line-of-sight test for area sweeps
 * (see {@code QueryCollect}).
 *
 * <ul>
 * <li>Paid only for candidates that passed the filter and the cap.</li>
 * <li>Two probes: the box centre, then near the top (a head over a waist-high wall is visible).</li>
 * <li>Terrain comes through {@link Solidity} so the walk is testable without a {@code World}.</li>
 * </ul>
 */
public final class Sight
{
    /** Under this distance, sight is assumed. */
    public static final double MIN_DISTANCE = 1.5;

    /** A third of a block: fine enough not to step over a thin diagonal wall. */
    public static final double STEP = 1.0 / 3.0;

    /** Fraction of box height the second probe aims at. */
    public static final double UPPER_PROBE = 0.85;

    @FunctionalInterface
    public interface Solidity
    {
        boolean isSolid(int x, int y, int z);
    }

    private Sight() {}

    /**
     * The world as a {@link Solidity} (sees everything without a world). Unloaded chunks count as solid
     * ({@link Blocks#isSolid}).
     */
    public static Solidity of(@Nullable World world)
    {
        if (world == null) return (x, y, z) -> false;
        return (x, y, z) -> Blocks.isSolid(world, x, y, z);
    }

    public static boolean clear(@Nullable World world, double fromX, double fromY, double fromZ, Bounds target) {
        return clear(of(world), fromX, fromY, fromZ, target);
    }

    public static boolean clear(Solidity terrain, double fromX, double fromY, double fromZ, Bounds target)
    {
        double centreY = target.centreY();
        if (open(terrain, fromX, fromY, fromZ, target.centreX(), centreY, target.centreZ(), target)) return true;

        double upperY = target.minY + target.height() * UPPER_PROBE;
        if (upperY == centreY) return false;
        return open(terrain, fromX, fromY, fromZ, target.centreX(), upperY, target.centreZ(), target);
    }

    public static boolean open(Solidity terrain, double fromX, double fromY, double fromZ,
                               double toX, double toY, double toZ) {
        return open(terrain, fromX, fromY, fromZ, toX, toY, toZ, null);
    }

    /**
     * Whether the straight line between two points passes through no solid block.
     *
     * @param skip the target's own box; the walk succeeds on entering it, so the block the target stands
     *             in (doorway, slab, plant) never occludes it
     */
    public static boolean open(Solidity terrain, double fromX, double fromY, double fromZ,
                               double toX, double toY, double toZ, @Nullable Bounds skip)
    {
        double dx = toX - fromX;
        double dy = toY - fromY;
        double dz = toZ - fromZ;

        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (distance <= MIN_DISTANCE) return true;

        double stepX = dx / distance * STEP;
        double stepY = dy / distance * STEP;
        double stepZ = dz / distance * STEP;

        int steps = (int) Math.floor(distance / STEP);
        double x = fromX;
        double y = fromY;
        double z = fromZ;

        for (int i = 1; i < steps; i++)
        {
            x += stepX;
            y += stepY;
            z += stepZ;
            if (skip != null && skip.contains(x, y, z)) return true;
            if (terrain.isSolid((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z))) return false;
        }
        return true;
    }
}
