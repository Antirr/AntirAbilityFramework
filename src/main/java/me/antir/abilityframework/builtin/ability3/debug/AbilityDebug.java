package me.antir.abilityframework.builtin.ability3.debug;

import com.hypixel.hytale.protocol.DebugShape;
import com.hypixel.hytale.server.core.modules.debug.DebugUtils;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.none.SelectInteraction;
import com.hypixel.hytale.server.core.universe.world.World;
import me.antir.abilityframework.data.combat.DamageTrace;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * One global toggle for ability debug visuals and hit reporting (/aaf debug).
 *
 * <p>Enabling also flips the engine's {@link SelectInteraction#SHOW_VISUAL_DEBUG}, so
 * engine selectors draw themselves: Horizontal/Stab render their swept frustum slices,
 * Raycast renders its ray arrow. Our own queries add what the engine can't know about
 * (the Sphere volume); DealDamage reports every hit (post-pipeline amount, cancellation)
 * to the casting player so "why no damage" is answerable in-game.
 */
public final class AbilityDebug
{
    public static final Vector3f SPHERE_COLOR = DebugUtils.COLOR_CYAN;
    /** Seconds a drawn shape lingers (fading). */
    public static final float SHAPE_SECONDS = 1.5f;

    /**
     * Distinct palette for envelope draws — the native selector debug varies its colors so
     * overlapping/successive shapes stay tellable apart; ours does the same.
     */
    private static final Vector3f[] PALETTE = {
        DebugUtils.COLOR_CYAN, DebugUtils.COLOR_YELLOW, DebugUtils.COLOR_MAGENTA, DebugUtils.COLOR_LIME,
        DebugUtils.COLOR_RED, DebugUtils.COLOR_BLUE, DebugUtils.COLOR_WHITE, DebugUtils.COLOR_TEAL,
        DebugUtils.COLOR_PURPLE, DebugUtils.COLOR_OLIVE };
    private static final java.util.concurrent.atomic.AtomicInteger COLOR_CURSOR = new java.util.concurrent.atomic.AtomicInteger();

    /** A fresh palette color per call — one distinct color per drawn envelope/cast. */
    public static Vector3f nextColor()
    {
        return PALETTE[Math.floorMod(COLOR_CURSOR.getAndIncrement(), PALETTE.length)];
    }

    /** A stable palette color for a recurring drawer (a projectile/area entity keeps its color across ticks). */
    public static Vector3f colorFor(int seed)
    {
        return PALETTE[Math.floorMod(seed, PALETTE.length)];
    }

    private AbilityDebug() {
    }

    /**
     * The state itself lives on {@link DamageTrace}, because the damage ledger has to record hits
     * built by gen-4, by an item default and by plain Java — none of which can see a gen-3 flag —
     * and two switches for one {@code /aaf debug} would drift the first time one was flipped alone.
     */
    public static boolean enabled() {
        return DamageTrace.on();
    }

    /** Toggles and returns the new state. */
    public static boolean toggle()
    {
        setEnabled(!enabled());
        return enabled();
    }

    public static void setEnabled(boolean on)
    {
        DamageTrace.setRecording(on);
        SelectInteraction.SHOW_VISUAL_DEBUG = on;
    }

    /** Draws a query sphere (DebugShape scale is the diameter). */
    public static void sphere(World world, Vector3d center, float radius)
    {
        sphere(world, center, radius, SPHERE_COLOR);
    }

    public static void sphere(World world, Vector3d center, double radius, Vector3f color)
    {
        if (world != null) DebugUtils.addSphere(world, center, color, 0.35f, radius * 2.0, SHAPE_SECONDS);
    }

    /** A thin debug line (rays, projectile path segments, placement traces). */
    public static void line(World world, Vector3d from, Vector3d to, Vector3f color)
    {
        if (world != null) DebugUtils.addLine(world, from, to, color, 0.04, SHAPE_SECONDS, DebugUtils.FLAG_FADE);
    }

    /** A small marker dot at a point of interest (spawn points, impacts). */
    public static void marker(World world, Vector3d at, Vector3f color)
    {
        if (world != null) DebugUtils.addSphere(world, at, color, 0.9f, 0.25, SHAPE_SECONDS);
    }

    /** A world-axis-aligned box, {@code sx/sy/sz} FULL edge lengths, centered on {@code center}. */
    public static void box(World world, Vector3d center, double sx, double sy, double sz, Vector3f color)
    {
        if (world == null) return;
        Matrix4d matrix = new Matrix4d().translation(center).scale(sx, sy, sz);
        DebugUtils.add(world, DebugShape.Cube, matrix, color, SHAPE_SECONDS, DebugUtils.FLAG_NO_SOLID);
    }

    /**
     * An ORIENTED box: {@code right/up/forward} are the box's unit local axes in world space,
     * {@code sx/sy/sz} the FULL extents along them. This is the primitive that lets a debug
     * draw match an oriented detection volume (a projectile HitShape in its velocity+roll
     * frame) instead of proxying it with an axis-aligned cube.
     */
    public static void orientedBox(World world, Vector3d center,
                                   double rx, double ry, double rz,
                                   double ux, double uy, double uz,
                                   double fx, double fy, double fz,
                                   double sx, double sy, double sz, Vector3f color)
    {
        if (world == null) return;
        // Columns = scaled local axes; translation·rotation·scale in one literal matrix.
        Matrix4d matrix = new Matrix4d(
            rx * sx, ry * sx, rz * sx, 0.0,
            ux * sy, uy * sy, uz * sy, 0.0,
            fx * sz, fy * sz, fz * sz, 0.0,
            center.x, center.y, center.z, 1.0);
        DebugUtils.add(world, DebugShape.Cube, matrix, color, SHAPE_SECONDS, DebugUtils.FLAG_NO_SOLID);
    }

    /** An upright cylinder centered on {@code center} (radius/height are the real detection dims). */
    public static void cylinder(World world, Vector3d center, double radius, double height, Vector3f color)
    {
        if (world == null) return;
        Matrix4d matrix = new Matrix4d().translation(center).scale(radius * 2.0, height, radius * 2.0);
        DebugUtils.add(world, DebugShape.Cylinder, matrix, color, SHAPE_SECONDS, DebugUtils.FLAG_NO_SOLID);
    }

    /**
     * An ORIENTED cylinder: axis along the frame's {@code up} vector (the unit debug cylinder's
     * own Y), {@code radius} in the right/forward plane, {@code height} the full axis length.
     * Matches a Disc HitShape evaluated in a projectile's velocity+roll frame.
     */
    public static void orientedCylinder(World world, Vector3d center,
                                        double rx, double ry, double rz,
                                        double ux, double uy, double uz,
                                        double fx, double fy, double fz,
                                        double radius, double height, Vector3f color)
    {
        if (world == null) return;
        double d = radius * 2.0;
        Matrix4d matrix = new Matrix4d(
            rx * d, ry * d, rz * d, 0.0,
            ux * height, uy * height, uz * height, 0.0,
            fx * d, fy * d, fz * d, 0.0,
            center.x, center.y, center.z, 1.0);
        DebugUtils.add(world, DebugShape.Cylinder, matrix, color, SHAPE_SECONDS, DebugUtils.FLAG_NO_SOLID);
    }
}
