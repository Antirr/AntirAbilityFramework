package me.antir.abilityframework.builtin.ability3.util;

/**
 * The {@code AbilityData} keys the wall probe publishes. They are the entire seam between finding a
 * wall and launching off one: the probe writes, {@code ApplyVelocity Space Data} reads, and neither
 * knows anything about the other beyond these names.
 *
 * <p>{@link #NORMAL} and {@link #LAUNCH} are VECTOR bases — the probe writes {@code X}, {@code Y} and
 * {@code Z} suffixed keys, which is the shape {@code ApplyVelocity}'s {@code "Key"} expects.
 *
 * <p>Content API: authored abilities name these directly, so renaming one breaks assets, not code.
 */
public final class WallKeys
{
    private WallKeys() {}

    /**
     * Base name of the wall's outward normal ({@code Wall.NormalX/Y/Z}) — straight away from the
     * surface. A launch along this is the pure "off the wall" component.
     */
    public static final String NORMAL = "Wall.Normal";

    /**
     * Base name of the blended launch direction ({@code Wall.LaunchX/Y/Z}) — the normal plus the
     * caster's travel flattened along the wall face. Launching along this goes out AND onward, which
     * is what lets consecutive wall jumps climb rather than stall.
     */
    public static final String LAUNCH = "Wall.Launch";

    /** How squarely the caster faces the wall: 1 = dead on, 0 = alongside, -1 = back to it. */
    public static final String FACING = "Wall.Facing";

    /** Which side the wall is on relative to the caster's facing: {@code +1} right, {@code -1} left. */
    public static final String SIDE = "Wall.Side";
}
