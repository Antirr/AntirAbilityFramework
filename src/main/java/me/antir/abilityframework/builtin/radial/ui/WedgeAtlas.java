package me.antir.abilityframework.builtin.radial.ui;

/**
 * GENERATED - do not edit by hand. Produced by {@code tools/genwedges.ps1} alongside the wedge
 * masks under {@code Common/UI/Custom/Radial/Wedges/}; rerun that script to change either.
 *
 * <p>Where each slice's art sits inside the wheel's {@value #CANVAS}px square. The renderer
 * draws every wedge straight into its own bounding box, so these offsets are exact by
 * construction; they are emitted rather than recomputed in Java because the box has to account
 * for the stroke width and the anti-aliased edge, and a formula duplicated across two languages
 * drifts the moment either side is touched.
 *
 * <h2>Two kinds of wedge</h2>
 * RING 0 slices are indexed by (count, index) - a ring of N gets N sectors covering the circle.
 * Every ring ABOVE it is indexed by ANGLE instead, and is always {@value #OUTER_SWEEP} degrees
 * wide. That difference is deliberate: laid out like the inner ring, a two-child menu would be
 * two HALF-RINGS, and since a click lands on a wedge's bounding BOX rather than on the wedge, a
 * half-ring's box covers the whole opposite side of the wheel and swallows every inner slice
 * underneath it. Fixed-width children fan out from the slice they belong to and stay local.
 *
 * <h2>Depth is bounded by pixels</h2>
 * {@value #RING_COUNT} rings is what the {@value #CANVAS}px canvas affords once each ring is
 * given the ~95px of radial thickness a stacked icon, caption and badge need. Adding a fourth
 * would put every ring under 80px, so it is not a matter of extending the generator's ring
 * table - the deep rings would have to give up their captions first.
 */
public final class WedgeAtlas
{
    /** The wheel-space square every offset below is measured in. */
    public static final int CANVAS = 1000;
    public static final int MAX_SLICES = 9;
    /** Rings the wheel can draw, ring 0 included - the wheel's maximum nesting depth. */
    public static final int RING_COUNT = 3;
    /** Angular width of every child slice, in degrees. */
    public static final double OUTER_SWEEP = 30;
    /**
     * Angular grid a fan is snapped to before its art is chosen. Each child ring ships one wedge
     * per step (360 / this) rather than one per angle a fan could reach; unsnapped, the 314
     * reachable angles cost 176 MB of the client's 256 MB custom-UI texture atlas and crashed
     * loading outright. A fan can therefore sit up to half a step off its parent, but it rotates
     * as a unit, so it still reads as belonging to the slice it grew out of.
     */
    public static final double OUTER_GRID = 7.5;

    /** Mid-radius of each ring's annulus - where that ring's icon/caption/badge stack rides. */
    private static final int[] CONTENT_RADIUS = { 210, 325, 440 };

    /** Ring 0, indexed by slice count (index 0 unused); {left, top, width, height} per slice. */
    private static final int[][] INNER = {
        {},
        { 230, 230, 540, 540 },
        { 230, 230, 271, 540,  499, 230, 271, 540 },
        { 230, 230, 271, 402,  499, 230, 271, 402,  269, 576, 462, 194 },
        { 230, 230, 271, 271,  499, 230, 271, 271,  499, 499, 271, 271,  230, 499, 271, 271 },
        { 345, 230, 310, 148,  589, 285, 181, 295,  499, 546, 256, 224,  245, 546, 256, 224,  230, 285, 181, 295 },
        { 269, 230, 232, 194,  499, 230, 232, 194,  631, 368, 139, 264,  499, 576, 232, 194,  269, 576, 232, 194,  230, 368, 139, 264 },
        { 386, 230, 228, 134,  566, 259, 196, 208,  618, 443, 152, 222,  499, 594, 209, 176,  292, 594, 209, 176,  230, 443, 152, 222,  238, 259, 196, 208 },
        { 312, 230, 189, 163,  499, 230, 189, 163,  607, 312, 163, 189,  607, 499, 163, 189,  499, 607, 189, 163,  312, 607, 189, 163,  230, 499, 163, 189,  230, 312, 163, 189 },
        { 411, 230, 178, 128,  552, 248, 179, 176,  631, 368, 139, 176,  597, 526, 168, 178,  499, 616, 171, 154,  330, 616, 171, 154,  235, 526, 168, 178,  230, 368, 139, 176,  269, 248, 179, 176 },
    };

    /** Child rings, [level - 1] then sorted by angle key; {key, left, top, width, height}. */
    private static final int[][] OUTER = {
        {
            0, 757, 404, 128, 192,
            75, 746, 453, 139, 191,
            150, 731, 500, 154, 189,
            225, 712, 535, 169, 195,
            300, 689, 570, 181, 199,
            375, 663, 603, 190, 199,
            450, 634, 634, 197, 197,
            525, 603, 663, 199, 190,
            600, 570, 689, 199, 181,
            675, 535, 712, 195, 169,
            750, 500, 731, 189, 154,
            825, 453, 746, 191, 139,
            900, 404, 757, 192, 128,
            975, 356, 746, 191, 139,
            1050, 311, 731, 189, 154,
            1125, 270, 712, 195, 169,
            1200, 231, 689, 199, 181,
            1275, 198, 663, 199, 190,
            1350, 169, 634, 197, 197,
            1425, 147, 603, 190, 199,
            1500, 130, 570, 181, 199,
            1575, 119, 535, 169, 195,
            1650, 115, 500, 154, 189,
            1725, 115, 453, 139, 191,
            1800, 115, 404, 128, 192,
            1875, 115, 356, 139, 191,
            1950, 115, 311, 154, 189,
            2025, 119, 270, 169, 195,
            2100, 130, 231, 181, 199,
            2175, 147, 198, 190, 199,
            2250, 169, 169, 197, 197,
            2325, 198, 147, 199, 190,
            2400, 231, 130, 199, 181,
            2475, 270, 119, 195, 169,
            2550, 311, 115, 189, 154,
            2625, 356, 115, 191, 139,
            2700, 404, 115, 192, 128,
            2775, 453, 115, 191, 139,
            2850, 500, 115, 189, 154,
            2925, 535, 119, 195, 169,
            3000, 570, 130, 199, 181,
            3075, 603, 147, 199, 190,
            3150, 634, 169, 197, 197,
            3225, 663, 198, 190, 199,
            3300, 689, 231, 181, 199,
            3375, 712, 270, 169, 195,
            3450, 731, 311, 154, 189,
            3525, 746, 356, 139, 191,
        },
        {
            0, 868, 374, 132, 252,
            75, 852, 438, 148, 250,
            150, 831, 501, 169, 245,
            225, 804, 551, 191, 250,
            300, 771, 600, 211, 250,
            375, 734, 647, 226, 246,
            450, 692, 692, 238, 238,
            525, 647, 734, 246, 226,
            600, 600, 771, 250, 211,
            675, 551, 804, 250, 191,
            750, 501, 831, 245, 169,
            825, 438, 852, 250, 148,
            900, 374, 868, 252, 132,
            975, 312, 852, 250, 148,
            1050, 254, 831, 245, 169,
            1125, 199, 804, 250, 191,
            1200, 150, 771, 250, 211,
            1275, 107, 734, 246, 226,
            1350, 70, 692, 238, 238,
            1425, 40, 647, 226, 246,
            1500, 18, 600, 211, 250,
            1575, 5, 551, 191, 250,
            1650, 0, 501, 169, 245,
            1725, 0, 438, 148, 250,
            1800, 0, 374, 132, 252,
            1875, 0, 312, 148, 250,
            1950, 0, 254, 169, 245,
            2025, 5, 199, 191, 250,
            2100, 18, 150, 211, 250,
            2175, 40, 107, 226, 246,
            2250, 70, 70, 238, 238,
            2325, 107, 40, 246, 226,
            2400, 150, 18, 250, 211,
            2475, 199, 5, 250, 191,
            2550, 254, 0, 245, 169,
            2625, 312, 0, 250, 148,
            2700, 374, 0, 252, 132,
            2775, 438, 0, 250, 148,
            2850, 501, 0, 245, 169,
            2925, 551, 5, 250, 191,
            3000, 600, 18, 250, 211,
            3075, 647, 40, 246, 226,
            3150, 692, 70, 238, 238,
            3225, 734, 107, 226, 246,
            3300, 771, 150, 211, 250,
            3375, 804, 199, 191, 250,
            3450, 831, 254, 169, 245,
            3525, 852, 312, 148, 250,
        },
    };
    private static final int OUTER_STRIDE = 5;

    private WedgeAtlas() {}

    /** Mid-radius of ring {@code level}'s annulus; clamped, so a stray level cannot throw. */
    public static int contentRadius(int level)
    {
        if (level < 0) level = 0;
        if (level >= CONTENT_RADIUS.length) level = CONTENT_RADIUS.length - 1;
        return CONTENT_RADIUS[level];
    }

    // ======================== RING 0 ========================
    /** {@code {left, top, width, height}} for slice {@code index} of a {@code count}-slice ring. */
    public static int[] bounds(int count, int index)
    {
        if (count < 1 || count > MAX_SLICES || index < 0 || index >= count) return null;
        int[] row = INNER[count];
        int at = index * 4;
        if (at + 3 >= row.length) return null;
        return new int[] { row[at], row[at + 1], row[at + 2], row[at + 3] };
    }

    public static String fill(int count, int index) {
        return "Radial/Wedges/Inner/N" + count + "/S" + index + ".png";
    }

    public static String rim(int count, int index) {
        return "Radial/Wedges/Inner/N" + count + "/S" + index + "_Rim.png";
    }

    // ======================== CHILD RINGS ========================
    /**
     * Snaps a fan's centre angle onto {@link #OUTER_GRID}. Callers must snap the PARENT angle
     * once and derive every child from the result, not snap each child: {@link #OUTER_SWEEP} is
     * a whole number of grid steps, so a snapped base keeps the fan exactly evenly spaced, while
     * snapping children individually would let neighbours round in opposite directions and leave
     * a visible ragged gap between two wedges that should be flush.
     */
    public static double snapOuter(double degrees) {
        return Math.floor(degrees / OUTER_GRID + 0.5) * OUTER_GRID;
    }

    /**
     * Quantises a child slice's centre angle to the key its art was rendered under: tenths of a
     * degree, normalised to [0, 3600).
     *
     * <p>{@code floor(x + 0.5)} rather than {@link Math#round}, because the generator performs the
     * identical rounding and PowerShell rounds halves to EVEN where Java rounds them UP. One
     * disagreement at a boundary would point a slice at a texture that does not exist.
     */
    public static int key(double angleDegrees)
    {
        double a = angleDegrees % 360.0;
        if (a < 0.0) a += 360.0;
        int k = (int) Math.floor(a * 10.0 + 0.5);
        return k >= 3600 ? k - 3600 : k;
    }

    /**
     * {@code {left, top, width, height}} for the wedge at {@code key} in child ring {@code level}
     * (1-based; ring 0 uses {@link #bounds}), or null if that ring or angle was never rendered.
     */
    public static int[] outerBounds(int level, int key)
    {
        if (level < 1 || level > OUTER.length) return null;
        int[] ring = OUTER[level - 1];
        int lo = 0, hi = ring.length / OUTER_STRIDE - 1;
        while (lo <= hi)
        {
            int mid = (lo + hi) >>> 1;
            int at = mid * OUTER_STRIDE;
            if (ring[at] == key) return new int[] { ring[at + 1], ring[at + 2], ring[at + 3], ring[at + 4] };
            if (ring[at] < key) lo = mid + 1;
            else hi = mid - 1;
        }
        return null;
    }

    public static String outerFill(int level, int key) {
        return "Radial/Wedges/Ring" + level + "/A" + key + ".png";
    }

    public static String outerRim(int level, int key) {
        return "Radial/Wedges/Ring" + level + "/A" + key + "_Rim.png";
    }
}
