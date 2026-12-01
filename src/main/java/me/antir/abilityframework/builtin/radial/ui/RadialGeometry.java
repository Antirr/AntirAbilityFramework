package me.antir.abilityframework.builtin.radial.ui;

import com.hypixel.hytale.server.core.ui.Anchor;
import com.hypixel.hytale.server.core.ui.PatchStyle;
import com.hypixel.hytale.server.core.ui.Value;

import javax.annotation.Nonnull;

/**
 * Where things sit on the wheel, and the two small UI objects the page writes.
 *
 * <p>Split out of the page because it is the half that is pure arithmetic: given a slice count and
 * an index you get an angle, and given an angle and a radius you get a box. Nothing here reads a
 * node or touches the client.
 */
public final class RadialGeometry
{
    /** Centre of the wheel's canvas, which every anchor below is measured from. */
    public static final int CENTRE = WedgeAtlas.CANVAS / 2;

    // ---- content stacks along the radius: icon high in the band, caption under it, badge below ----
    public static final int ICON_SIZE = 40;
    public static final int ICON_DY = -24;
    public static final int LABEL_DY = 16;
    public static final int LABEL_WIDTH = 120;
    public static final int LABEL_HEIGHT = 28;
    public static final int BADGE_DY = 40;
    public static final int BADGE_WIDTH = 88;
    public static final int BADGE_HEIGHT = 18;

    private RadialGeometry() {}

    /**
     * Where ring 0's slices sit for a given count. Always an even spread of {@code 360/count}; what
     * changes is the PHASE — how far the whole arrangement is rotated off twelve o'clock — chosen
     * so each count reads as a deliberate shape rather than "whatever the maths produced":
     *
     * <table>
     *   <tr><td>1</td><td>top</td></tr>
     *   <tr><td>2</td><td>left, right</td></tr>
     *   <tr><td>3</td><td>upper-left, upper-right, bottom — a point-DOWN triangle</td></tr>
     *   <tr><td>4</td><td>the four diagonals</td></tr>
     *   <tr><td>5,7,9</td><td>one at top, the rest spread evenly below it</td></tr>
     *   <tr><td>6,8</td><td>spread evenly, straddling the vertical so nothing sits at top</td></tr>
     * </table>
     *
     * <p>So: ODD counts put a slice at twelve o'clock (phase 0) and EVEN counts straddle it (phase
     * of half a step), which is what makes both look symmetric about the vertical axis. Three is
     * the single exception — the even rule would point the triangle UP, and a wheel of three reads
     * better with the odd one out at the bottom and a clear gap at the top.
     *
     * <p>Phases are negative so the sequence always begins at the upper-LEFT and runs clockwise;
     * the first node in a menu should land where a reader starts, not wherever the phase maths
     * happened to leave it.
     *
     * <p>Screen Y grows downward, so -90 degrees is up.
     */
    public static void angles(int count, @Nonnull double[] out)
    {
        if (count <= 0) return;

        double step = 360.0 / count;
        double phase = count == 3 ? -60.0 : (count % 2 == 0 ? -step / 2.0 : 0.0);
        for (int i = 0; i < count; i++) out[i] = -90.0 + phase + i * step;
    }

    /**
     * A content box centred on the slice at {@code degrees}, {@code radius} out from the middle,
     * nudged {@code offsetY} pixels down the screen. The nudge is plain vertical rather than radial
     * so an icon and its caption stay stacked the same way whichever direction the slice points —
     * text that drifted sideways on the left half of the wheel would read as a bug.
     */
    @Nonnull
    public static Anchor boxAt(double degrees, int radius, int width, int height, int offsetY)
    {
        double radians = Math.toRadians(degrees);
        int centreX = (int) Math.round(CENTRE + Math.cos(radians) * radius);
        int centreY = (int) Math.round(CENTRE + Math.sin(radians) * radius) + offsetY;
        return anchor(centreX - width / 2, centreY - height / 2, width, height);
    }

    @Nonnull
    public static Anchor anchor(int left, int top, int width, int height)
    {
        Anchor anchor = new Anchor();
        anchor.setLeft(Value.of(left));
        anchor.setTop(Value.of(top));
        anchor.setWidth(Value.of(width));
        anchor.setHeight(Value.of(height));
        return anchor;
    }

    /**
     * A tinted copy of a mask texture. The texture path goes in every time because a Background
     * write REPLACES the whole patch style — sending colour alone would leave the tile as a plain
     * rectangle, which is the blocky look these round masks exist to get rid of.
     */
    @Nonnull
    public static PatchStyle tinted(@Nonnull String texturePath, @Nonnull String color)
    {
        PatchStyle style = new PatchStyle(Value.of(texturePath));
        style.setColor(Value.of(color));
        return style;
    }
}
