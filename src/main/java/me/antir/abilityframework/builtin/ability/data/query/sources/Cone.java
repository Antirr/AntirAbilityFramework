package me.antir.abilityframework.builtin.ability.data.query.sources;

/**
 * Whether a box falls inside an arc; pure numbers, so testable without a world.
 *
 * <p>Approximate: tests the box centre, then the box point closest to the aim line (centre projected
 * onto the line, clamped into the box), which decides everything but grazing corners.
 */
public final class Cone
{
    /** Below this distance a point counts as in front. */
    private static final double EPSILON = 1.0e-6;

    private Cone() {}

    /**
     * @param dirX   normalised aim
     * @param reach  clamps the projection onto the aim line
     * @param minDot cosine of the half angle; -1 is a full sphere
     */
    public static boolean contains(Bounds bounds, double originX, double originY, double originZ,
                                   double dirX, double dirY, double dirZ, double reach, double minDot)
    {
        // Origin inside the box: point-blank always connects.
        if (bounds.contains(originX, originY, originZ)) return true;

        if (facing(bounds.centreX(), bounds.centreY(), bounds.centreZ(),
            originX, originY, originZ, dirX, dirY, dirZ, minDot)) return true;

        double along = (bounds.centreX() - originX) * dirX
            + (bounds.centreY() - originY) * dirY
            + (bounds.centreZ() - originZ) * dirZ;
        // Behind the caster; clamping to zero would hit things at the caster's back.
        if (along <= 0.0) return false;
        if (along > reach) along = reach;

        double x = originX + dirX * along;
        double y = originY + dirY * along;
        double z = originZ + dirZ * along;
        return facing(bounds.clampX(x), bounds.clampY(y), bounds.clampZ(z),
            originX, originY, originZ, dirX, dirY, dirZ, minDot);
    }

    public static boolean facing(double x, double y, double z,
                                 double originX, double originY, double originZ,
                                 double dirX, double dirY, double dirZ, double minDot)
    {
        double dx = x - originX;
        double dy = y - originY;
        double dz = z - originZ;

        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (length <= EPSILON) return true;
        return (dx * dirX + dy * dirY + dz * dirZ) / length >= minDot;
    }

    /** Cosine of the half angle for a full width in degrees; 360 is exactly -1 (everything). */
    public static double minDot(double fullDegrees)
    {
        double half = Math.toRadians(fullDegrees * 0.5);
        return half >= Math.PI ? -1.0 : Math.cos(half);
    }
}
