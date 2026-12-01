package me.antir.abilityframework.builtin.ability.data.query;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.protocol.DebugShape;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.modules.debug.DebugUtils;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.none.SelectInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import org.joml.Matrix4d;
import org.joml.Vector3d;

import org.joml.Vector3fc;

import javax.annotation.Nullable;

/**
 * Sweep debugging: the switch, the wireframe of the volume about to be tested (drawn by the source,
 * the only thing that knows its shape), and the {@link QueryCollector} tally explaining where
 * candidates went.
 *
 * <ul>
 * <li>{@link #enabled} also reads the engine's {@link SelectInteraction#SHOW_VISUAL_DEBUG}
 *     ({@code /hitdetection}), and {@link #setEnabled} sets it by default: {@code Horizontal} queries are
 *     engine selectors drawn under the engine's flag, and contribute no outline of their own.</li>
 * <li>Static, off by default: a developer switch, not ability state.</li>
 * </ul>
 */
public final class QueryDebug
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    private static final float SECONDS = 5.0f;

    /**
     * Same flags as engine selectors. Not {@code FLAG_NO_SOLID}: colour rides the solid fill, so
     * wireframes render colourless. Legibility comes from {@link #OPACITY} instead.
     */
    private static final int FLAGS = DebugUtils.FLAG_FADE;

    private static final float OPACITY = 0.25f;


    /** Window in which an identical tally line is not re-sent to chat. */
    private static final long QUIET_NANOS = 1_000_000_000L;

    private static final double MIN_LENGTH = 0.001;

    /** Minimum drawn thickness, so a zero-thickness cut is visible. */
    private static final double MIN_THICKNESS = 0.05;

    private static volatile boolean own;

    @Nullable
    private static volatile String lastLine;
    private static volatile long lastAt;

    private final World world;
    private final Vector3fc colour;

    private QueryDebug(World world, Vector3fc colour)
    {
        this.world = world;
        this.colour = colour;
    }

    // ======================== THE SWITCH ========================
    public static boolean enabled() {
        return own || SelectInteraction.SHOW_VISUAL_DEBUG;
    }

    /** Our own switch, as opposed to riding {@code /hitdetection}. */
    public static boolean explicit() {
        return own;
    }

    public static boolean following() {
        return SelectInteraction.SHOW_VISUAL_DEBUG;
    }

    /**
     * @param engine also set the engine's flag (lights engine selectors, but also every native swing in
     *               render distance)
     */
    public static void setEnabled(boolean enabled, boolean engine)
    {
        own = enabled;
        if (engine) SelectInteraction.SHOW_VISUAL_DEBUG = enabled;
    }

    /** Sets the engine's flag alone (e.g. to view native swings without framework sweeps). */
    public static void setEngine(boolean enabled) {
        SelectInteraction.SHOW_VISUAL_DEBUG = enabled;
    }

    /**
     * Opens a draw for one sweep, or null. Colour is stable per source so repeating sweeps keep their
     * colour. Member-only sources (no position, often ticking fast) are not drawn; they still reach the
     * log via {@link #report}.
     */
    @Nullable
    public static QueryDebug open(AbilityContext ctx, IQuerySource source)
    {
        if (!enabled() || ctx.probing) return null;
        if ((source.kinds() & (QueryKind.ENTITY.bit() | QueryKind.BLOCK.bit())) == 0) return null;

        World world = ctx.world();
        return world == null ? null : new QueryDebug(world, colourFor(source));
    }

    private static Vector3fc colourFor(IQuerySource source)
    {
        int hash = System.identityHashCode(source);
        return DebugUtils.INDEXED_COLORS[Math.floorMod(hash, DebugUtils.INDEXED_COLORS.length)];
    }

    // ======================== SHAPES ========================
    // Shapes take radii / half-extents, as sources hold them; conversion to packet scale happens here.
    public void sphere(Vector3d centre, double radiusX, double radiusY, double radiusZ)
    {
        Matrix4d matrix = new Matrix4d()
            .translate(centre.x, centre.y, centre.z)
            .scale(radiusX * 2.0, radiusY * 2.0, radiusZ * 2.0);
        DebugUtils.add(this.world, DebugShape.Sphere, matrix, this.colour, OPACITY, SECONDS, FLAGS);
    }

    public void box(Vector3d centre, double halfX, double halfY, double halfZ)
    {
        Matrix4d matrix = new Matrix4d()
            .translate(centre.x, centre.y, centre.z)
            .scale(halfX * 2.0, halfY * 2.0, halfZ * 2.0);
        DebugUtils.add(this.world, DebugShape.Cube, matrix, this.colour, OPACITY, SECONDS, FLAGS);
    }

    /** An oriented box (blade); the only shape that shows roll. Basis columns: right, up, forward. */
    public void orientedBox(Vector3d centre, Vector3d right, Vector3d up, Vector3d forward,
                            double halfRight, double halfUp, double halfForward)
    {
        Matrix4d matrix = new Matrix4d().set(
            right.x, right.y, right.z, 0.0,
            up.x, up.y, up.z, 0.0,
            forward.x, forward.y, forward.z, 0.0,
            centre.x, centre.y, centre.z, 1.0);
        matrix.scale(halfRight * 2.0, halfUp * 2.0, halfForward * 2.0);
        DebugUtils.add(this.world, DebugShape.Cube, matrix, this.colour, OPACITY, SECONDS, FLAGS);
    }

    /** An upright column from a centre and half height. */
    public void cylinder(Vector3d centre, double radius, double halfHeight)
    {
        Matrix4d matrix = new Matrix4d()
            .translate(centre.x, centre.y, centre.z)
            .scale(radius * 2.0, halfHeight * 2.0, radius * 2.0);
        DebugUtils.add(this.world, DebugShape.Cylinder, matrix, this.colour, OPACITY, SECONDS, FLAGS);
    }

    /** One block cell at 1.05 scale (as engine block inspectors) to avoid z-fighting. */
    public void block(int x, int y, int z)
    {
        DebugUtils.addCube(this.world, x + 0.5, y + 0.5, z + 0.5, this.colour, 1.05, SECONDS);
    }

    public void line(Vector3d from, Vector3d to, double thickness)
    {
        // Lines use the packet's fixed opacity; there is no overload.
        if (from.distanceSquared(to) < MIN_LENGTH) return;
        DebugUtils.addLine(this.world, from, to, this.colour,
            Math.max(MIN_THICKNESS, thickness), SECONDS, FLAGS);
    }

    public void ray(Vector3d from, Vector3d direction, double reach, double thickness)
    {
        line(from, new Vector3d(direction).mul(reach).add(from), thickness);
    }

    /**
     * A cone drawn as a level sector (the packet has no arbitrary-axis cone) plus an arrow for pitch.
     *
     * @param angle full angle in degrees
     */
    public void sector(Vector3d apex, Vector3d direction, double reach, double angle)
    {
        // The packet's heading is atan2(x, z), half a turn from the framework's atan2(-x, -z).
        double heading = Math.atan2(direction.x, direction.z);
        DebugUtils.addSector(this.world, apex.x, apex.y, apex.z, heading, reach,
            Math.toRadians(angle), this.colour, OPACITY, SECONDS, FLAGS);
        ray(apex, direction, reach, MIN_THICKNESS);
    }

    // ======================== THE TALLY ========================
    /** Reports one sweep's tally to the log and, optionally, to the caster's chat (NPC sweeps: log only). */
    public static void report(AbilityContext ctx, String source, String key, QueryCollector collector,
                              boolean toChat)
    {
        if (!enabled() || ctx.probing) return;

        String line = "[query] " + source + (key == null || key.isEmpty() ? "" : " '" + key + "'")
            + " " + collector.tally();
        LOGGER.atInfo().log("%s", line);

        if (!toChat) return;

        Ref<EntityStore> caster = ctx.getCasterRef();
        if (caster == null || !caster.isValid()) return;

        PlayerRef player = ctx.getComponent(caster, PlayerRef.getComponentType());
        if (player != null && !repeat(caster.getIndex(), line)) player.sendMessage(Message.raw(line));
    }

    /**
     * Whether the same caster was just sent this exact line within {@link #QUIET_NANOS}. One remembered
     * slot: enough to silence a pulse repeating an identical tally; alternating lines still print.
     */
    private static boolean repeat(int caster, String line)
    {
        String key = caster + line;
        long now = System.nanoTime();

        if (key.equals(lastLine) && now - lastAt < QUIET_NANOS) return true;

        lastLine = key;
        lastAt = now;
        return false;
    }
}
