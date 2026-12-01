package me.antir.abilityframework.builtin.ability3.util;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

/**
 * Shared 2D (XZ) facing tests for the damage path. The native block is a YAW cone —
 * {@code AngledWielding} normalizes the attacker→defender angle against the defender's yaw and
 * ignores pitch entirely (a hit from directly above still lands in the frontal arc) — so these
 * deliberately drop the Y component rather than using {@code Vector3d.angle}.
 *
 * <p>Head rotation is preferred over body yaw: a player's guard follows where they are LOOKING,
 * which is the axis the client renders the guard pose along.
 */
public final class Facing
{
    private Facing() {}

    /**
     * True when {@code other} lies within {@code halfAngleDeg} either side of {@code entity}'s
     * facing. A half-angle of 90 is the front hemisphere (the native {@code Angle 0 /
     * AngleDistance 90}); 180 is omnidirectional. Point-blank overlap counts as frontal — at
     * zero horizontal separation there is no meaningful direction to test.
     */
    public static boolean inFrontalCone(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity,
                                        Ref<EntityStore> other, float halfAngleDeg)
    {
        if (halfAngleDeg >= 180f) return entity != null && entity.isValid() && other != null && other.isValid();
        return alignment(accessor, entity, other) >= (float) Math.cos(Math.toRadians(halfAngleDeg));
    }

    /**
     * How SQUARELY {@code entity} is facing {@code other}: the cosine of the horizontal angle between
     * them, in {@code [-1, 1]}. 1 is dead ahead, 0 is directly to the side, -1 is behind.
     *
     * <p>This is the raw dot product — no trigonometry, no inverse cosine — because it exists to be
     * multiplied into things on the damage path. Content scales windows and scores by it directly
     * rather than converting to degrees first: an angle is for reading, a cosine is for arithmetic.
     *
     * <p>Returns 1 (perfectly head-on) for point-blank overlap, matching {@link #inFrontalCone}: at
     * zero horizontal separation there is no meaningful direction to measure. Returns -1 for an
     * invalid pair, which reads as "as far off-axis as possible" and so never grants a bonus.
     */
    public static float alignment(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity,
                                  Ref<EntityStore> other)
    {
        if (entity == null || !entity.isValid() || other == null || !other.isValid()) return -1f;

        TransformComponent entityTransform = accessor.getComponent(entity, TransformComponent.getComponentType());
        TransformComponent otherTransform = accessor.getComponent(other, TransformComponent.getComponentType());
        if (entityTransform == null || otherTransform == null) return -1f;

        double toX = otherTransform.getPosition().x() - entityTransform.getPosition().x();
        double toZ = otherTransform.getPosition().z() - entityTransform.getPosition().z();
        double toLengthSq = toX * toX + toZ * toZ;
        if (toLengthSq < 1.0e-6) return 1f;

        double facingX;
        double facingZ;
        HeadRotation head = accessor.getComponent(entity, HeadRotation.getComponentType());
        if (head != null)
        {
            Vector3d direction = head.getDirection();
            facingX = direction.x;
            facingZ = direction.z;
        }
        else
        {
            // Body-yaw fallback, matching the engine's forward convention.
            float yaw = entityTransform.getRotation().yaw();
            facingX = -Math.sin(yaw);
            facingZ = -Math.cos(yaw);
        }

        double facingLengthSq = facingX * facingX + facingZ * facingZ;
        if (facingLengthSq < 1.0e-6) return -1f;

        return (float) ((facingX * toX + facingZ * toZ) / Math.sqrt(facingLengthSq * toLengthSq));
    }

    /**
     * Turns an {@link #alignment} into a multiplier for a window, a score, or anything else that
     * should be worth less when it is met off-axis.
     *
     * <p>{@code penalty} is how much is lost at a dead-side (90 degree) meeting: 0 removes the
     * mechanic entirely, 1 takes all of it. {@code floor} keeps a sliver alive so a steeply-angled
     * defence is very hard rather than arithmetically impossible.
     *
     * <p>Linear in the cosine on purpose — one subtract and one multiply, on a path that runs per
     * hit — and the cosine's own curvature already does the right thing: it stays near 1 through the
     * first 30 degrees (meeting something roughly head-on should not be punished for being slightly
     * off) and then falls away sharply toward the flank.
     */
    public static float offAxisFactor(float alignment, float penalty, float floor)
    {
        if (penalty <= 0f) return 1f;
        float factor = 1f - penalty * (1f - Math.max(0f, alignment));
        return Math.max(floor, factor);
    }
}
