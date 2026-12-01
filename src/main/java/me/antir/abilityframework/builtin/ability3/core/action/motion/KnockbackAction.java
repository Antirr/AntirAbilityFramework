package me.antir.abilityframework.builtin.ability3.core.action.motion;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.protocol.ChangeVelocityType;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.util.Kinematics;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import org.joml.Vector3d;

/** Pushes every gathered target away from the caster via the engine knockback component. */
public class KnockbackAction implements Action
{
    public static final BuilderCodec<KnockbackAction> CODEC = BuilderCodec.builder(KnockbackAction.class, KnockbackAction::new)
        .append(new KeyedCodec<>("Strength", ScaledFloat.CODEC), (a, v) -> a.strength = v, a -> a.strength)
        .documentation("Horizontal impulse away from the caster.").add()
        .append(new KeyedCodec<>("Vertical", ScaledFloat.CODEC), (a, v) -> a.vertical = v, a -> a.vertical)
        .documentation("Upward impulse component.").add()
        .append(new KeyedCodec<>("ChargeScale", com.hypixel.hytale.codec.Codec.BOOLEAN), (a, v) -> a.chargeScale = v, a -> a.chargeScale)
        .documentation("Multiply the impulse by the charge fraction (Charge phase).").add()
        .append(new KeyedCodec<>("AirScale", ScaledFloat.CODEC), (a, v) -> a.airScale = v, a -> a.airScale)
        .documentation("Multiplier applied to the whole impulse for an AIRBORNE target (default 0.6, the "
            + "framework-wide air softening — it is what keeps juggling from compounding). Raise to 1 for a "
            + "launcher meant to work mid-air. Uniform, so the push direction is unchanged.").add()
        .build();

    private ScaledFloat strength = ScaledFloat.of(0.3f);
    private ScaledFloat vertical = ScaledFloat.of(0.2f);
    private ScaledFloat airScale = ScaledFloat.of(0.6f);
    private boolean chargeScale;

    public KnockbackAction() {}

    public KnockbackAction(ScaledFloat strength, ScaledFloat vertical)
    {
        this.strength = strength;
        this.vertical = vertical;
    }

    @Override
    public void link(LinkContext ctx)
    {
        strength.resolve(ctx, "Strength");
        vertical.resolve(ctx, "Vertical");
        airScale.resolve(ctx, "AirScale");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        TransformComponent casterTransform = ctx.commandBuffer.getComponent(ctx.caster, TransformComponent.getComponentType());
        if (casterTransform == null) return;

        Vector3d casterPos = casterTransform.getPosition();
        float force = ctx.scaled(strength);
        float up = ctx.scaled(vertical);
        if (chargeScale)
        {
            force *= ctx.chargeFraction;
            up *= ctx.chargeFraction;
        }
        for (int i = 0; i < ctx.targetCount; i++)
        {
            TransformComponent targetTransform = ctx.commandBuffer.getComponent(ctx.targets[i], TransformComponent.getComponentType());
            if (targetTransform == null) continue;
            Vector3d targetPos = targetTransform.getPosition();
            double dx = targetPos.x - casterPos.x;
            double dz = targetPos.z - casterPos.z;
            double lengthSq = dx * dx + dz * dz;
            if (lengthSq < 1.0e-6)
            {
                dx = 0.0;
                dz = 1.0;
            }
            else
            {
                double inv = 1.0 / Math.sqrt(lengthSq);
                dx *= inv;
                dz *= inv;
            }
            Vector3d impulse = new Vector3d(dx * force, up, dz * force);
            Kinematics.applyAirScale(ctx.commandBuffer, ctx.targets[i], impulse, ctx.scaled(airScale));
            Kinematics.knockback(ctx, ctx.targets[i], impulse, ChangeVelocityType.Add);
        }
    }
}
