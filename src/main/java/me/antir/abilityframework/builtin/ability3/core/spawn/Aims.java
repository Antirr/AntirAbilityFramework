package me.antir.abilityframework.builtin.ability3.core.spawn;

import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import org.joml.Vector3d;

/**
 * The built-in aims: {@code CasterLook} (down the caster's look), {@code ToFirstTarget}
 * (at the first target's chest, falling back to the look). Registered by
 * {@link SpawnStrategies#bootstrap()}.
 */
public final class Aims
{
    public static final AimStrategy CASTER_LOOK = new CasterLook();
    public static final AimStrategy TO_FIRST_TARGET = new ToFirstTarget();

    private Aims() {}

    static class CasterLook implements AimStrategy
    {
        @Override
        public Vector3d direction(AbilityContext ctx, Vector3d from)
        {
            HeadRotation head = ctx.commandBuffer.getComponent(ctx.caster, HeadRotation.getComponentType());
            if (head == null) head = ctx.commandBuffer.getComponent(ctx.self, HeadRotation.getComponentType());
            return head != null ? new Vector3d(head.getDirection()).normalize() : null;
        }
    }

    static final class ToFirstTarget extends CasterLook
    {
        @Override
        public Vector3d direction(AbilityContext ctx, Vector3d from)
        {
            if (ctx.targetCount > 0)
            {
                TransformComponent target = ctx.commandBuffer.getComponent(ctx.targets[0], TransformComponent.getComponentType());
                if (target != null)
                {
                    Vector3d dir = new Vector3d(target.getPosition()).add(0.0, 0.9, 0.0).sub(from);
                    if (dir.lengthSquared() > 1.0e-9) return dir.normalize();
                }
            }
            return super.direction(ctx, from);
        }
    }
}
