package me.antir.abilityframework.builtin.ability3.core.action.motion;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Falloff;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.ChangeVelocityType;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import me.antir.abilityframework.builtin.ability3.core.query.EntityReach;
import me.antir.abilityframework.builtin.ability3.core.query.EntityScan;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.ConstructFilter;
import me.antir.abilityframework.builtin.ability3.core.shape.SphereShape;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.core.shape.Shape;
import me.antir.abilityframework.builtin.ability3.core.shape.ShapeValue;
import me.antir.abilityframework.builtin.ability3.util.Kinematics;
import org.joml.Vector3d;

/**
 * Pushes or pulls every entity inside a shape around ctx.self (design doc 8.7): one
 * spatial query on the bounding sphere, shape-predicate filter, falloff-scaled velocity
 * toward/away from the center via the engine knockback component.
 *
 * <pre>{ "Type": "ApplyImpulse", "Shape": { "Type": "Sphere", "Radius": 5.0 },
 *   "Mode": "Pull", "Strength": 0.6, "Falloff": "Linear" }</pre>
 */
public class ApplyImpulseAction implements Action
{
    public enum Mode
    {
        Push,
        Pull;

        public static final EnumCodec<Mode> CODEC = new EnumCodec<>(Mode.class);
    }

    public static final BuilderCodec<ApplyImpulseAction> CODEC = BuilderCodec.builder(ApplyImpulseAction.class, ApplyImpulseAction::new)
        .append(new KeyedCodec<>("Shape", ShapeValue.CODEC, true), (a, v) -> a.shape = v, a -> a.shape).add()
        .append(new KeyedCodec<>("Mode", Mode.CODEC), (a, v) -> a.mode = v, a -> a.mode).add()
        .append(new KeyedCodec<>("Strength", ScaledFloat.CODEC), (a, v) -> a.strength = v, a -> a.strength).add()
        .append(new KeyedCodec<>("Vertical", ScaledFloat.CODEC), (a, v) -> a.vertical = v, a -> a.vertical).add()
        .append(new KeyedCodec<>("Falloff", Falloff.CODEC), (a, v) -> a.falloff = v, a -> a.falloff).add()
        .append(new KeyedCodec<>("Filter", ConstructFilter.CODEC), (a, v) -> a.filter = v, a -> a.filter).add()
        .append(new KeyedCodec<>("IncludeCaster", Codec.BOOLEAN), (a, v) -> a.includeCaster = v, a -> a.includeCaster).add()
        .append(new KeyedCodec<>("Scope", EntityScan.Scope.CODEC), (a, v) -> a.scope = v, a -> a.scope)
        .documentation("Spatial set to affect: Tangible (players+mobs, default), Items, or All.").add()
        .build();

    private ShapeValue shape = ShapeValue.of(new SphereShape(4.0f));
    private Mode mode = Mode.Push;
    private ScaledFloat strength = ScaledFloat.of(0.5f);
    private ScaledFloat vertical = ScaledFloat.of(0.0f);
    private Falloff falloff = Falloff.Linear;
    private ConstructFilter filter;
    private boolean includeCaster;
    private EntityScan.Scope scope = EntityScan.Scope.Tangible;

    @Override
    public void link(LinkContext ctx)
    {
        shape.resolve(ctx, "Shape", true);
        strength.resolve(ctx, "Strength");
        vertical.resolve(ctx, "Vertical");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        Shape resolved = shape.get(ctx);
        if (resolved == null) return;

        TransformComponent transform = ctx.commandBuffer.getComponent(ctx.self, TransformComponent.getComponentType());
        if (transform == null) return;

        Vector3d center = new Vector3d(transform.getPosition());
        double bounding = resolved.boundingRadius();
        float force = ctx.scaled(strength);
        float up = ctx.scaled(vertical);
        double sign = mode == Mode.Pull ? -1.0 : 1.0;

        EntityScan.nearby(ctx.commandBuffer, center, bounding, scope, target ->
                    applyTo(ctx, resolved, center, bounding, force, up, sign, target),
            target -> (includeCaster
                    || (!AbilityContext.sameEntity(target, ctx.caster) && !AbilityContext.sameEntity(target, ctx.self)))
                && EntityReach.allows(ctx, target));
    }

    private void applyTo(AbilityContext ctx, Shape resolved, Vector3d center, double bounding, float force, float up, double sign, Ref<EntityStore> target)
    {
        TransformComponent targetTransform = ctx.commandBuffer.getComponent(target, TransformComponent.getComponentType());
        if (targetTransform == null) return;

        Vector3d position = targetTransform.getPosition();
        double dx = position.x - center.x;
        double dy = position.y - center.y;
        double dz = position.z - center.z;
        if (!resolved.contains(dx, dy, dz)) return;
        if (filter != null && !filter.test(ctx, target)) return;

        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double scale = falloff.scale(distance, bounding);
        if (scale <= 0.0) return;

        double nx;
        double nz;
        if (distance < 1.0e-6)
        {
            nx = 0.0;
            nz = 1.0;
        } else
        {
            nx = dx / distance;
            nz = dz / distance;
        }
        Kinematics.knockback(ctx, target,
            new Vector3d(nx * force * scale * sign, up * scale, nz * force * scale * sign), ChangeVelocityType.Add);
    }
}
