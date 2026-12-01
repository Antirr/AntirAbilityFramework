package me.antir.abilityframework.builtin.ability3.core.action.motion;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.teleport.Teleport;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import com.hypixel.hytale.math.vector.Rotation3f;
import org.joml.Vector3d;

/**
 * Rotates the caster's view by a yaw delta — a scripted camera turn mid-choreography
 * (Horizontal Square's 127° spin between slashes). Implemented as an in-place managed
 * teleport ({@link Teleport}, the {@link BlinkAction} pattern) so the client accepts the
 * new facing instead of rubber-banding; a pending teleport this tick wins and the turn
 * is skipped.
 *
 * <p>JSON: {@code {"Type": "Turn", "Yaw": 127}} — positive turns right, negative left.
 */
public class TurnAction implements Action
{
    public static final BuilderCodec<TurnAction> CODEC = BuilderCodec.builder(TurnAction.class, TurnAction::new)
        .append(new KeyedCodec<>("Yaw", ScaledFloat.CODEC, true), (a, v) -> a.yaw = v, a -> a.yaw)
        .documentation("Yaw delta in degrees (positive = right). Scales per level.").add()
        .build();

    private ScaledFloat yaw = ScaledFloat.of(0.0f);

    @Override
    public void link(LinkContext ctx)
    {
        yaw.resolve(ctx, "Yaw");
        yaw.validateRange(ctx, "Yaw", -360.0f, 360.0f);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        HeadRotation head = ctx.commandBuffer.getComponent(ctx.caster, HeadRotation.getComponentType());
        TransformComponent transform = ctx.commandBuffer.getComponent(ctx.caster, TransformComponent.getComponentType());
        if (head == null || transform == null) return;
        if (ctx.commandBuffer.getComponent(ctx.caster, Teleport.getComponentType()) != null) return;

        Rotation3f rotation = new Rotation3f(head.getRotation());
        rotation.setYaw(rotation.yaw() + ctx.scaled(yaw));
        ctx.commandBuffer.addComponent(ctx.caster, Teleport.getComponentType(),
            Teleport.createForPlayer(new Vector3d(transform.getPosition()), rotation));
    }
}
