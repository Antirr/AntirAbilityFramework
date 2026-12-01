package me.antir.abilityframework.builtin.ability.data.constructEntity.structure;

import org.joml.Vector3d;

import javax.annotation.Nullable;

/**
 * Which way a structure faces ({@link #octantOf}, {@link #toLocal}) and which way it forms
 * ({@link #sweepOf}, {@link #offset}). Figures are authored in their own frame looking down {@code -Z}.
 *
 * <ul>
 * <li>Both snap to eight horizontal directions. Quarter turns are exact lattice maps; the odd (45
 *     degree) octants sample per world block, so straight walls become staircases. Figures are
 *     differences of solids, so a one-block band stays watertight on every axis at 45 degrees.</li>
 * <li>Diagonals cost more: {@link Figure#extent} widens to the corner, and a diagonal sweep walks a
 *     skewed index space about four times the cube (three quarters skipped before any read).</li>
 * <li>Everything is index arithmetic: resume state is a figure index plus a cursor, raze re-walks the
 *     same indices, and every decode is injective (no position written twice).</li>
 * </ul>
 */
public final class Orientation
{
    /** World-aligned; decodes as {@link #PLUS_Z} everywhere. */
    public static final byte NONE = 0;

    public static final byte PLUS_X = 1;
    public static final byte MINUS_X = 2;
    public static final byte PLUS_Y = 3;
    public static final byte MINUS_Y = 4;
    public static final byte PLUS_Z = 5;
    public static final byte MINUS_Z = 6;

    /** Horizontal diagonals. Numbered after the six axes; the values are persisted. */
    public static final byte PLUS_X_PLUS_Z = 7;
    public static final byte PLUS_X_MINUS_Z = 8;
    public static final byte MINUS_X_PLUS_Z = 9;
    public static final byte MINUS_X_MINUS_Z = 10;

    /** {@link #offset} for an index that names no lattice point. */
    public static final long SKIP = Long.MIN_VALUE;

    /** Per-octant yaw cos/sin as a table, so quarter turns are exactly 0 and 1. */
    private static final float[] COS = {1.0f, 0.70710678f, 0.0f, -0.70710678f, -1.0f, -0.70710678f, 0.0f, 0.70710678f};
    private static final float[] SIN = {0.0f, 0.70710678f, 1.0f, 0.70710678f, 0.0f, -0.70710678f, -1.0f, -0.70710678f};

    /** Three biased 21-bit signed offsets packed into one long, allocation-free in the hot walk. */
    private static final int BIAS = 1 << 20;
    private static final long FIELD = (1L << 21) - 1L;

    private Orientation() {}

    // ======================== AUTHORING THE FRAME ========================
    /**
     * The eighth-turn carrying a figure's forward onto this look, from the engine's yaw
     * {@code atan2(-x, -z)}. Horizontal only.
     *
     * @return 0..7; 0 for a look that is vertical or missing
     */
    public static byte octantOf(@Nullable Vector3d look)
    {
        if (look == null) return 0;
        if (Math.abs(look.x) < 1.0e-9 && Math.abs(look.z) < 1.0e-9) return 0;

        int octant = (int) Math.round(Math.atan2(-look.x, -look.z) / (Math.PI / 4.0));
        return (byte) (octant & 7);
    }

    public static boolean diagonal(byte octant) {
        return (octant & 1) != 0;
    }

    /** The formation direction for this look, snapped to one of ten: vertical if dominant, else the eight horizontal (never combined). */
    public static byte sweepOf(@Nullable Vector3d look)
    {
        if (look == null) return NONE;

        double ax = Math.abs(look.x);
        double ay = Math.abs(look.y);
        double az = Math.abs(look.z);
        if (ay >= ax && ay >= az) return look.y > 0.0 ? PLUS_Y : MINUS_Y;

        // Same snap as the facing, so boundary looks cannot round differently.
        return switch (octantOf(look))
        {
            case 0 -> MINUS_Z;
            case 1 -> MINUS_X_MINUS_Z;
            case 2 -> MINUS_X;
            case 3 -> MINUS_X_PLUS_Z;
            case 4 -> PLUS_Z;
            case 5 -> PLUS_X_PLUS_Z;
            case 6 -> PLUS_X;
            default -> PLUS_X_MINUS_Z;
        };
    }

    // ======================== THE WALK ========================
    /**
     * Index steps for a full walk: the cube, or about four times it for a diagonal sweep. Pacing must use
     * this, or diagonal builds take four times as long as authored.
     */
    public static long span(int side, byte sweep)
    {
        if (!isDiagonal(sweep)) return (long) side * side * side;

        long plane = 2L * side - 1L;
        return plane * plane * side;
    }

    /**
     * Decodes one walk index into a packed world offset from the centre, or {@link #SKIP}.
     *
     * <p>Axis sweeps: the slow digit lands on the sweep axis, so planes complete as a wavefront.
     * Diagonal sweeps change basis: slow digit {@code u = ±x ± z}, medium {@code v} perpendicular;
     * mismatched parity (half-integer points) and corners outside the cube are skipped.
     */
    public static long offset(long index, int side, int extent, byte sweep)
    {
        if (isDiagonal(sweep)) return skewed(index, side, extent, sweep);

        int fast = (int) (index % side) - extent;
        int medium = (int) (index / side % side) - extent;
        int slow = (int) (index / ((long) side * side));

        return switch (sweep)
        {
            case PLUS_X -> pack(slow - extent, fast, medium);
            case MINUS_X -> pack(extent - slow, fast, medium);
            case PLUS_Y -> pack(fast, slow - extent, medium);
            case MINUS_Y -> pack(fast, extent - slow, medium);
            case MINUS_Z -> pack(fast, medium, extent - slow);
            default -> pack(fast, medium, slow - extent);
        };
    }

    private static long skewed(long index, int side, int extent, byte sweep)
    {
        int plane = 2 * side - 1;
        int limit = 2 * extent;

        int y = (int) (index % side) - extent;
        int v = (int) (index / side % plane) - limit;
        int u = (int) (index / ((long) side * plane)) - limit;

        // Unlike parity names a half-integer point.
        int sum = u + v;
        if ((sum & 1) != 0) return SKIP;

        int alongX = sum >> 1;
        int alongZ = (u - v) >> 1;
        if (alongX < -extent || alongX > extent || alongZ < -extent || alongZ > extent) return SKIP;

        // Signs applied here, so all four diagonals share one decode.
        return switch (sweep)
        {
            case PLUS_X_PLUS_Z -> pack(alongX, y, alongZ);
            case PLUS_X_MINUS_Z -> pack(alongX, y, -alongZ);
            case MINUS_X_PLUS_Z -> pack(-alongX, y, alongZ);
            default -> pack(-alongX, y, -alongZ);
        };
    }

    private static boolean isDiagonal(byte sweep) {
        return sweep >= PLUS_X_PLUS_Z;
    }

    // ======================== THE WALK, RUN BACKWARDS ========================
    /**
     * How far along the sweep an offset lies (the slow digit at that position). Lets a teardown sort
     * ledger positions back into the build's plane order; positions sharing a value form one plane.
     */
    public static int along(int dx, int dy, int dz, byte sweep)
    {
        return switch (sweep)
        {
            case PLUS_X -> dx;
            case MINUS_X -> -dx;
            case PLUS_Y -> dy;
            case MINUS_Y -> -dy;
            case MINUS_Z -> -dz;
            case PLUS_X_PLUS_Z -> dx + dz;
            case PLUS_X_MINUS_Z -> dx - dz;
            case MINUS_X_PLUS_Z -> dz - dx;
            case MINUS_X_MINUS_Z -> -dx - dz;
            // PLUS_Z and NONE.
            default -> dz;
        };
    }

    /** The opposite sweep, for unwinding. {@link #NONE} (which means {@code +Z}) reverses to {@link #MINUS_Z}. */
    public static byte reverse(byte sweep)
    {
        return switch (sweep)
        {
            case PLUS_X -> MINUS_X;
            case MINUS_X -> PLUS_X;
            case PLUS_Y -> MINUS_Y;
            case MINUS_Y -> PLUS_Y;
            case MINUS_Z -> PLUS_Z;
            case PLUS_X_PLUS_Z -> MINUS_X_MINUS_Z;
            case MINUS_X_MINUS_Z -> PLUS_X_PLUS_Z;
            case PLUS_X_MINUS_Z -> MINUS_X_PLUS_Z;
            case MINUS_X_PLUS_Z -> PLUS_X_MINUS_Z;
            default -> MINUS_Z;
        };
    }

    /**
     * Turns a packed world offset into the figure's own frame, so containment tests the shape as
     * written (indices always mean world positions, for build and raze alike). Floats, never rounded:
     * diagonal octants land between blocks.
     *
     * @param out receives the figure-space offset as x, y, z
     */
    public static void toLocal(long world, byte octant, float[] out)
    {
        float x = x(world);
        float z = z(world);
        out[1] = y(world);

        if (octant == 0)
        {
            out[0] = x;
            out[2] = z;
            return;
        }

        float cos = COS[octant];
        float sin = SIN[octant];
        out[0] = x * cos - z * sin;
        out[2] = x * sin + z * cos;
    }

    // ======================== PACKING ========================
    public static long pack(int x, int y, int z)
    {
        return ((long) (x + BIAS) & FIELD) << 42
            | ((long) (y + BIAS) & FIELD) << 21
            | ((long) (z + BIAS) & FIELD);
    }

    public static int x(long packed) {
        return (int) (packed >>> 42 & FIELD) - BIAS;
    }

    public static int y(long packed) {
        return (int) (packed >>> 21 & FIELD) - BIAS;
    }

    public static int z(long packed) {
        return (int) (packed & FIELD) - BIAS;
    }

    public static String nameOfSweep(byte sweep)
    {
        return switch (sweep)
        {
            case PLUS_X -> "+X";
            case MINUS_X -> "-X";
            case PLUS_Y -> "+Y";
            case MINUS_Y -> "-Y";
            case PLUS_Z -> "+Z";
            case MINUS_Z -> "-Z";
            case PLUS_X_PLUS_Z -> "+X+Z";
            case PLUS_X_MINUS_Z -> "+X-Z";
            case MINUS_X_PLUS_Z -> "-X+Z";
            case MINUS_X_MINUS_Z -> "-X-Z";
            default -> "none";
        };
    }
}
