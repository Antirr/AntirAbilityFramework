package me.antir.abilityframework.builtin.ability3.core.shape;

/**
 * A mutable world-space axis-aligned box, written into by {@link Shape#worldAABB} so callers can
 * reuse one instance across a hot loop (allocation-free broad-phase / spatial-index bounds — the
 * pattern Hytale's TriggerVolumeShape.getWorldAABB uses with out-params).
 */
public final class Aabb
{
    public double minX, minY, minZ, maxX, maxY, maxZ;

    public Aabb() {}

    public void set(double minX, double minY, double minZ, double maxX, double maxY, double maxZ)
    {
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
    }

    /** Sets the box from a world-space center and per-axis half-extents. */
    public void setCenterExtents(double cx, double cy, double cz, double hx, double hy, double hz)
    {
        set(cx - hx, cy - hy, cz - hz, cx + hx, cy + hy, cz + hz);
    }

    public boolean contains(double x, double y, double z)
    {
        return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }

    public boolean intersects(Aabb o)
    {
        return minX <= o.maxX && maxX >= o.minX
            && minY <= o.maxY && maxY >= o.minY
            && minZ <= o.maxZ && maxZ >= o.minZ;
    }
}
