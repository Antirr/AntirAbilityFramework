package me.antir.abilityframework.builtin.ability.data.query.sources;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.spatial.SpatialResource;
import com.hypixel.hytale.server.core.modules.collision.CollisionModule;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Where a sweep starts and which way it points, shared by every world source.
 *
 * <ul>
 * <li>Origin is the eye (model eye height), not the feet; the engine's own selector starts at the
 *     feet, so level swings pass under targets.</li>
 * <li>Direction is the head's, not the body's, so pitch counts.</li>
 * </ul>
 */
public final class Aim
{
    private static final double MIN_LENGTH_SQ = 1.0e-9;

    private Aim() {}

    /** The caster's eye position, or null without a transform. */
    @Nullable
    public static Vector3d origin(AbilityContext ctx) {
        return originOf(ctx, ctx.getCasterRef());
    }

    /** Any entity's eye position (e.g. a loop's victim; see {@link SweepOrigin}). */
    @Nullable
    public static Vector3d originOf(AbilityContext ctx, @Nullable Ref<EntityStore> ref)
    {
        if (ref == null || !ref.isValid()) return null;
        ComponentAccessor<EntityStore> store = ctx.getStore();

        TransformComponent transform = store.getComponent(ref, TransformComponent.getComponentType());
        if (transform == null) return null;

        Vector3d origin = new Vector3d(transform.getPosition());
        ModelComponent model = store.getComponent(ref, ModelComponent.getComponentType());
        if (model != null) origin.add(0.0, model.getModel().getEyeHeight(ref, store), 0.0);
        return origin;
    }

    /** The caster's look direction, normalised, or null. */
    @Nullable
    public static Vector3d direction(AbilityContext ctx) {
        return direction(ctx.getStore(), ctx.getCasterRef());
    }

    /** For callers without a cast (construct ticks, owner look-ups). */
    @Nullable
    public static Vector3d direction(ComponentAccessor<EntityStore> store, @Nullable Ref<EntityStore> ref)
    {
        if (ref == null || !ref.isValid()) return null;

        HeadRotation head = store.getComponent(ref, HeadRotation.getComponentType());
        if (head == null) return null;

        Vector3d dir = new Vector3d(head.getDirection());
        if (dir.lengthSquared() < MIN_LENGTH_SQ) return null;
        return dir.normalize();
    }

    /**
     * Yaw and pitch producing this direction: the single inverse of the engine's
     * {@code z = cos(pitch) * -cos(yaw)} (zero yaw looks down {@code -Z}). Roll is left untouched.
     *
     * @param direction any non-degenerate heading; need not be normalised
     */
    public static void rotationOf(Vector3d direction, Rotation3f out)
    {
        double length = direction.length();
        if (length < 1.0e-6) return;

        double x = direction.x / length;
        double y = direction.y / length;
        double z = direction.z / length;

        out.setPitch((float) Math.asin(Math.max(-1.0, Math.min(1.0, y))));
        out.setYaw((float) Math.atan2(-x, -z));
    }

    /**
     * The caster's full basis with roll folded in, for roll-sensitive shapes (blades). Right is derived
     * from yaw, not {@code cross(forward, worldUp)}, so it survives looking straight up or down.
     *
     * @return false when there is no head, leaving the vectors untouched
     */
    public static boolean basis(AbilityContext ctx, Vector3d forward, Vector3d right, Vector3d up)
    {
        Ref<EntityStore> caster = ctx.getCasterRef();
        if (caster == null || !caster.isValid()) return false;

        HeadRotation head = ctx.getStore().getComponent(caster, HeadRotation.getComponentType());
        if (head == null) return false;

        Rotation3f rotation = head.getRotation();
        forward.set(head.getDirection());
        if (forward.lengthSquared() < MIN_LENGTH_SQ) return false;
        forward.normalize();

        double yaw = rotation.yaw();
        right.set(Math.cos(yaw), 0.0, -Math.sin(yaw));
        forward.cross(right.x, right.y, right.z, up).negate();

        // Roll rotates right/up about forward.
        double roll = rotation.roll();
        if (Math.abs(roll) > 1.0e-6)
        {
            double cos = Math.cos(roll);
            double sin = Math.sin(roll);
            double rx = right.x * cos + up.x * sin;
            double ry = right.y * cos + up.y * sin;
            double rz = right.z * cos + up.z * sin;
            up.set(up.x * cos - right.x * sin, up.y * cos - right.y * sin, up.z * cos - right.z * sin);
            right.set(rx, ry, rz);
        }
        return true;
    }

    /**
     * Every tangible entity within {@code range} of a point, appended to {@code out}. Uses the collision
     * tree only (the engine selector's union also includes item drops).
     *
     * <p>The engine returns a thread-local list, so results are copied out before any nested scan can
     * overwrite it.
     */
    public static void nearby(AbilityContext ctx, Vector3d centre, double range, List<Ref<EntityStore>> out) {
        nearby(ctx.getStore(), centre, range, out);
    }

    /** Store-only form, for area sweeps that have no cast. */
    public static void nearby(ComponentAccessor<EntityStore> store, Vector3d centre, double range,
                              List<Ref<EntityStore>> out)
    {
        List<Ref<EntityStore>> found = SpatialResource.getThreadLocalReferenceList();
        store.getResource(CollisionModule.get().getTangibleEntitySpatialResourceType())
            .getSpatialStructure().collect(centre, range, found);

        for (int i = 0; i < found.size(); i++)
        {
            Ref<EntityStore> ref = found.get(i);
            if (ref != null && ref.isValid()) out.add(ref);
        }
    }
}
