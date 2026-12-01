package me.antir.abilityframework.builtin.ability7.world;

/**
 * Smooth value noise keyed on world coordinates only, bit-for-bit gen-4's ({@code Shelter.Placed.noise}),
 * so a ported blast or shelter wobbles in exactly the same blocks, and repeated beats from one centre
 * agree instead of eroding. Copied rather than called because gen-4 keeps it package-private.
 */
final class Noise
{
    private Noise() {}

    /** In [0, 1]. */
    static double at(double x, double y, double z)
    {
        int x0 = (int) Math.floor(x);
        int y0 = (int) Math.floor(y);
        int z0 = (int) Math.floor(z);
        double fx = ease(x - x0);
        double fy = ease(y - y0);
        double fz = ease(z - z0);

        double c000 = lattice(x0, y0, z0);
        double c100 = lattice(x0 + 1, y0, z0);
        double c010 = lattice(x0, y0 + 1, z0);
        double c110 = lattice(x0 + 1, y0 + 1, z0);
        double c001 = lattice(x0, y0, z0 + 1);
        double c101 = lattice(x0 + 1, y0, z0 + 1);
        double c011 = lattice(x0, y0 + 1, z0 + 1);
        double c111 = lattice(x0 + 1, y0 + 1, z0 + 1);

        double x00 = c000 + (c100 - c000) * fx;
        double x10 = c010 + (c110 - c010) * fx;
        double x01 = c001 + (c101 - c001) * fx;
        double x11 = c011 + (c111 - c011) * fx;
        double y0v = x00 + (x10 - x00) * fy;
        double y1v = x01 + (x11 - x01) * fy;
        return y0v + (y1v - y0v) * fz;
    }

    /** Clamped Hermite ease, zero slope at both ends (gen-4's {@code CraterShape.ease}). */
    static double ease(double u)
    {
        if (u <= 0.0) return 0.0;
        if (u >= 1.0) return 1.0;
        return u * u * (3.0 - 2.0 * u);
    }

    private static double lattice(int x, int y, int z)
    {
        long h = x * 0x9E3779B97F4A7C15L ^ y * 0xC2B2AE3D27D4EB4FL ^ z * 0x165667B19E3779F9L;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        return (h >>> 11) * 0x1.0p-53;
    }
}
