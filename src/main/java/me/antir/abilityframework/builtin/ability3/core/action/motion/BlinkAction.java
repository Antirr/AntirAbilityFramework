package me.antir.abilityframework.builtin.ability3.core.action.motion;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.teleport.Teleport;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import org.joml.Vector3d;
import org.joml.Vector4d;

/**
 * Teleports the caster — the "blink" that powered {@code /aaf vfx flash}, lifted into the action DSL.
 * Rather than writing the transform directly, it adds a {@link Teleport} component so {@code TeleportSystems}
 * emits the managed client teleport packet (the client tracks the move instead of rubber-banding).
 *
 * <p>Two destinations, selected by {@code To}:
 * <ul>
 *   <li>{@code Look} (default) — a fixed {@code Distance} along the caster's look, keeping facing;</li>
 *   <li>{@code Target} — the first gathered target's point ({@code ctx.hitLocations[0]}). This is the
 *       reusable "teleport to a point" the throw-follow uses: a {@code Gripped} query supplies the point
 *       ahead of a thrown entity and Blink just goes there. {@code Face:true} turns the caster to look at
 *       the target on arrival.</li>
 * </ul>
 *
 * <p>JSON: {@code {"Type": "Blink", "Distance": 6.0}} or {@code {"Type": "Blink", "To": "Target", "Face": true}}
 */
public class BlinkAction implements Action
{
    public static final BuilderCodec<BlinkAction> CODEC = BuilderCodec.builder(BlinkAction.class, BlinkAction::new)
        .append(new KeyedCodec<>("Distance", ScaledFloat.CODEC), (a, v) -> a.distance = v, a -> a.distance)
        .documentation("Look mode: blink distance in blocks along the look direction (default 6). Scales per level.").add()
        .append(new KeyedCodec<>("ChargeScale", Codec.BOOLEAN), (a, v) -> a.chargeScale = v, a -> a.chargeScale)
        .documentation("Multiply the distance by the charge fraction (Charge phase).").add()
        .<String>append(new KeyedCodec<>("To", Codec.STRING), (a, v) -> a.to = v != null ? v : "Look", a -> a.to)
        .documentation("\"Look\" (default) blinks along your aim; \"Target\" blinks to the first gathered target's point.").add()
        .<Boolean>append(new KeyedCodec<>("Face", Codec.BOOLEAN), (a, v) -> a.face = v != null && v, a -> a.face)
        .documentation("Target mode: turn to face the target entity on arrival (default false = keep facing).").add()
        .append(new KeyedCodec<>("Behind", ScaledFloat.CODEC), (a, v) -> a.behind = v, a -> a.behind)
        .documentation("Target mode: instead of the gathered point, arrive this many blocks BEHIND the target entity (behind its own facing), e.g. a backstab blink (default 0 = use the point).").add()
        .build();

    private ScaledFloat distance = ScaledFloat.of(6.0f);
    private boolean chargeScale;
    private String to = "Look";
    private boolean face = false;
    private ScaledFloat behind = ScaledFloat.of(0.0f);

    @Override
    public void link(LinkContext ctx)
    {
        distance.resolve(ctx, "Distance");
        distance.validateRange(ctx, "Distance", 0.0f, 256.0f);
        behind.resolve(ctx, "Behind");
        if (!to.equals("Look") && !to.equals("Target")) ctx.error("unknown To \"" + to + "\" (Look|Target)");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        HeadRotation head = ctx.commandBuffer.getComponent(ctx.caster, HeadRotation.getComponentType());
        TransformComponent transform = ctx.commandBuffer.getComponent(ctx.caster, TransformComponent.getComponentType());
        if (head == null || transform == null) return;

        // A pending teleport already owns this tick's destination — don't stack a second.
        if (ctx.commandBuffer.getComponent(ctx.caster, Teleport.getComponentType()) != null) return;

        Vector3d dest;
        Rotation3f rotation = head.getRotation();

        if (to.equals("Target"))
        {
            if (ctx.targetCount == 0) return;
            Ref<EntityStore> target = ctx.targets[0];

            float behindV = behind.value(ctx);
            if (behindV > 0.0f)
            {
                // Arrive BEHIND the target relative to ITS facing (a backstab blink). Needs the entity, not
                // the gathered point: dest = targetPos - targetForward * Behind, then look at the target.
                if (target == null || !target.isValid()) return;
                Vector3d targetPos = entityPos(ctx, target);
                Vector3d fwd = entityForward(ctx, target);
                dest = new Vector3d(targetPos).sub(fwd.mul(behindV));
                if (face)
                {
                    Vector3d dir = new Vector3d(targetPos).sub(dest);
                    if (dir.lengthSquared() > 1.0e-8) rotation = Rotation3f.lookAt(dir.x, dir.y, dir.z);
                }
            }
            else
            {
                if (!ctx.hasHitLocation[0]) return; // no point supplied — nothing to blink to
                Vector4d point = ctx.hitLocations[0];
                dest = new Vector3d(point.x, point.y, point.z);
                if (face)
                {
                    // Look at the actual target ENTITY from the arrival point — full yaw AND pitch via the
                    // engine's own direction→rotation, so a straight-up throw makes you look up at it (my old
                    // yaw-only version skipped facing entirely when the target was mostly overhead/below).
                    Vector3d faceTo = target != null && target.isValid() ? entityPos(ctx, target) : new Vector3d(point.x, point.y, point.z);
                    Vector3d dir = new Vector3d(faceTo).sub(dest);
                    if (dir.lengthSquared() > 1.0e-8) rotation = Rotation3f.lookAt(dir.x, dir.y, dir.z);
                }
            }
        }
        else
        {
            float dist = ctx.scaled(distance);
            if (chargeScale) dist *= ctx.chargeFraction;
            Vector3d dir = new Vector3d(head.getDirection());
            if (dir.lengthSquared() > 1.0e-6) dir.normalize();
            dest = new Vector3d(transform.getPosition()).add(dir.mul(dist));
        }

        ctx.commandBuffer.addComponent(ctx.caster, Teleport.getComponentType(), Teleport.createForPlayer(dest, rotation));
    }

    private static Vector3d entityPos(AbilityContext ctx, Ref<EntityStore> entity)
    {
        TransformComponent t = ctx.store.getComponent(entity, TransformComponent.getComponentType());
        return t != null ? new Vector3d(t.getPosition()) : new Vector3d();
    }

    /** The entity's horizontal facing (unit), from its head look; falls back to body yaw, then +Z. */
    private static Vector3d entityForward(AbilityContext ctx, Ref<EntityStore> entity)
    {
        HeadRotation head = ctx.store.getComponent(entity, HeadRotation.getComponentType());
        Vector3d fwd = head != null ? new Vector3d(head.getDirection()) : new Vector3d(0.0, 0.0, 1.0);
        fwd.y = 0.0;
        if (fwd.lengthSquared() < 1.0e-6) fwd.set(0.0, 0.0, 1.0);
        return fwd.normalize();
    }
}
