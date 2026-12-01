package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.debug.DebugUtils;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.markers.combat.Guard;
import me.antir.abilityframework.builtin.ability.components.markers.combat.Parry;
import org.joml.Vector3d;
import org.joml.Vector3fc;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Debug output for the defence path (guard and parry), whose whole effect is an absence and so is
 * otherwise invisible. Off by default; gated before any string is built.
 *
 * <ul>
 * <li>Log: to the server log, not chat, so it survives headless runs and can be pasted.</li>
 * <li>Shapes (second switch, implies the log): arcs on the ground while a stance is up
 *     ({@link #drawStance}), redrawn at a hit with a line to the attacker ({@link #drawHit}), and a
 *     ball for what the hit became ({@link #drawOutcome}).</li>
 * <li>Follows {@code QueryDebug}'s drawing conventions: fade only, opacity rather than
 *     {@code FLAG_NO_SOLID} (which renders colourless), heading in the packet's {@code atan2(x, z)}.</li>
 * </ul>
 */
public final class CombatMarkerDebug
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    /** Fade only: the combination every engine selector draws with. */
    private static final int FLAGS = DebugUtils.FLAG_FADE;

    /** Faint enough to stand inside a two-hundred-degree wedge and still see the fight. */
    private static final float OPACITY = 0.22f;

    /** How far arcs are drawn. Arbitrary: a stance has an angle but no reach. */
    private static final double ARC_RADIUS = 3.5;

    /** Where the arcs sit on the carrier: at the feet, so they read as ground markings. */
    private static final double ARC_HEIGHT = 0.05;

    /** How long a hit's drawing lingers, and how big the outcome ball is. */
    private static final float HIT_SECONDS = 1.5f;
    private static final double OUTCOME_SCALE = 0.55;

    private static final Vector3fc GUARD_COLOUR = DebugUtils.COLOR_TEAL;

    /** Hot, so a window is never mistaken for the guard behind it. */
    private static final Vector3fc PARRY_COLOUR = DebugUtils.COLOR_YELLOW;

    /**
     * A window whose clock ran out but the sweep has not collected (expiry is staggered over ten
     * ticks), so a dead wedge is not mistaken for a broken parry.
     */
    private static final Vector3fc EXPIRED_COLOUR = DebugUtils.COLOR_GRAY;

    /** Where the blow came from. Neutral: the outcome ball judges it. */
    private static final Vector3fc INCOMING_COLOUR = DebugUtils.COLOR_WHITE;

    private static final double INCOMING_THICKNESS = 0.06;

    /** The three things a defended hit can become. */
    public static final Vector3fc OUTCOME_PARRIED = DebugUtils.COLOR_LIME;
    public static final Vector3fc OUTCOME_GUARDED = DebugUtils.COLOR_CYAN;
    public static final Vector3fc OUTCOME_PIERCED = DebugUtils.COLOR_RED;

    private static volatile boolean enabled;
    private static volatile boolean shapes;

    private CombatMarkerDebug() {}

    // ======================== THE SWITCHES ========================
    /** Whether the defence path is reporting what it decided, to the log. */
    public static boolean enabled() {
        return enabled;
    }

    public static void setEnabled(boolean on) {
        enabled = on;
    }

    /** Whether the arcs are being drawn. Implies {@link #enabled()}: shapes without the log lines are not enough. */
    public static boolean shapes() {
        return shapes && enabled;
    }

    public static void setShapes(boolean on) {
        shapes = on;
    }

    /** One line; callers gate on {@link #enabled()} before building the message. */
    public static void log(String message) {
        LOGGER.atInfo().log("[combat] %s", message);
    }

    // ======================== THE SHAPES ========================
    /**
     * The wedges a carrier is currently defending with, drawn on the ground at their feet.
     *
     * @param seconds how long to leave them up: the sweep interval plus a margin, so a held stance
     *                reads as continuous
     */
    public static void drawStance(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> carrier,
                                  @Nullable Guard guard, @Nullable Parry parry, long tick, float seconds)
    {
        if (!shapes() || (guard == null && parry == null) || !carrier.isValid()) return;

        World world = store.getExternalData().getWorld();
        TransformComponent transform = store.getComponent(carrier, TransformComponent.getComponentType());
        if (world == null || transform == null) return;

        Vector3d at = transform.getPosition();
        if (at == null || transform.getRotation() == null) return;

        // The same vector the arc test uses; deriving it twice once let both agree while pointing the
        // wrong way.
        Vector3d look = DynamicMarkerSystems.facingOf(store, carrier);
        if (look == null) return;

        // The sector packet's heading is atan2(x, z), as QueryDebug. Yaw conversion happens once, in
        // facingOf, and was measured, not derived.
        double heading = Math.atan2(look.x, look.z);

        // Narrower parry wedge drawn on top of the guard wedge it usually sits inside.
        if (guard != null) sector(world, at, heading, guard.angle(), GUARD_COLOUR, seconds);
        if (parry != null)
            sector(world, at, heading, parry.angle(),
                parry.expired(tick) ? EXPIRED_COLOUR : PARRY_COLOUR, seconds);
    }

    /**
     * The same wedges at the moment of a hit, plus a line back to whoever threw it. Redrawn because
     * the stance sweep's arcs may be stale. No line means the attacker did not resolve to an entity
     * (such a source measures 180 degrees off, outside every arc).
     */
    public static void drawHit(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> defender,
                               @Nullable Ref<EntityStore> attacker, @Nullable Guard guard,
                               @Nullable Parry parry, long tick)
    {
        if (!shapes() || (guard == null && parry == null)) return;

        drawStance(store, defender, guard, parry, tick, HIT_SECONDS);

        World world = store.getExternalData().getWorld();
        if (world == null || attacker == null || !attacker.isValid()) return;

        Vector3d from = chest(store, defender);
        Vector3d to = chest(store, attacker);
        if (from == null || to == null || from.distanceSquared(to) < 0.001) return;

        DebugUtils.addLine(world, from, to, INCOMING_COLOUR, INCOMING_THICKNESS, HIT_SECONDS, FLAGS);
    }

    /**
     * What the hit became, as a ball on the defender. Called from the outcome methods, since host
     * modifiers may change the outcome after the branch.
     */
    public static void drawOutcome(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> defender,
                                   @Nonnull Vector3fc colour)
    {
        if (!shapes()) return;

        World world = store.getExternalData().getWorld();
        Vector3d at = chest(store, defender);
        if (world == null || at == null) return;

        DebugUtils.addSphere(world, at, colour, OPACITY, OUTCOME_SCALE, HIT_SECONDS);
    }

    /**
     * One wedge, from a half angle: a mark's {@code angle()} is the largest deviation it answers, and
     * the packet's sector takes the full angle.
     */
    private static void sector(World world, Vector3d at, double heading, float halfAngle,
                               Vector3fc colour, float seconds)
    {
        double full = Math.min(360.0, halfAngle * 2.0);
        if (full <= 0.0) return;

        DebugUtils.addSector(world, at.x, at.y + ARC_HEIGHT, at.z, heading, ARC_RADIUS,
            Math.toRadians(full), colour, OPACITY, seconds, FLAGS);
    }

    /** Roughly chest height on a carrier, so a line between two of them clears the ground. */
    @Nullable
    private static Vector3d chest(Store<EntityStore> store, Ref<EntityStore> ref)
    {
        if (!ref.isValid()) return null;

        TransformComponent transform = store.getComponent(ref, TransformComponent.getComponentType());
        Vector3d at = transform == null ? null : transform.getPosition();
        return at == null ? null : new Vector3d(at.x, at.y + 1.0, at.z);
    }
}
