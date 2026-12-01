package me.antir.abilityframework.builtin.ability3.core.action.spawn;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.TargetUtil;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import org.joml.Vector3d;

/**
 * Teleports each target construct to the caster's look point (entity-tool-style
 * repositioning): <pre>{"Type": "ArcaneMoveConstruct", "Range": 14.0}</pre>
 * Falls back to a point Range blocks along the caster's look when no block is hit.
 */
public class MoveConstructAction implements Action
{
    public static final BuilderCodec<MoveConstructAction> CODEC = BuilderCodec.builder(MoveConstructAction.class, MoveConstructAction::new)
        .append(new KeyedCodec<>("Range", ScaledFloat.CODEC), (a, v) -> a.range = v, a -> a.range).add()
        .append(new KeyedCodec<>("YOffset", ScaledFloat.CODEC), (a, v) -> a.yOffset = v, a -> a.yOffset)
        .documentation("Lift above the hit point so the construct doesn't clip the ground.").add()
        .build();

    private ScaledFloat range = ScaledFloat.of(12.0f);
    private ScaledFloat yOffset = ScaledFloat.of(1.0f);

    public MoveConstructAction() {}

    /** Code-authoring: {@code new MoveConstructAction(14f, 1f)}. */
    public MoveConstructAction(float range, float yOffset) { this.range = ScaledFloat.of(range); this.yOffset = ScaledFloat.of(yOffset); }

    @Override
    public void link(LinkContext ctx)
    {
        range.resolve(ctx, "Range");
        yOffset.resolve(ctx, "YOffset");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        Vector3d destination = TargetUtil.getTargetLocation(ctx.caster, range.value(ctx), ctx.commandBuffer);
        if (destination == null)
        {
            destination = pointAlongLook(ctx);
            if (destination == null) return;
        }
        destination.add(0.0, yOffset.value(ctx), 0.0);
        for (int i = 0; i < ctx.targetCount; i++)
        {
            Ref<EntityStore> target = ctx.targets[i];
            if (target == null || !target.isValid()) continue;
            TransformComponent transform = ctx.commandBuffer.getComponent(target, TransformComponent.getComponentType());
            if (transform != null) transform.teleportPosition(destination);
        }
    }

    private Vector3d pointAlongLook(AbilityContext ctx)
    {
        TransformComponent transform = ctx.commandBuffer.getComponent(ctx.caster, TransformComponent.getComponentType());
        HeadRotation head = ctx.commandBuffer.getComponent(ctx.caster, HeadRotation.getComponentType());
        if (transform == null || head == null) return null;
        Vector3d origin = new Vector3d(transform.getPosition());
        ModelComponent model = ctx.commandBuffer.getComponent(ctx.caster, ModelComponent.getComponentType());
        if (model != null) origin.add(0.0, model.getModel().getEyeHeight(ctx.caster, ctx.commandBuffer), 0.0);
        Vector3d direction = new Vector3d(head.getDirection());
        if (direction.lengthSquared() < 1.0e-9) return null;
        return origin.add(direction.normalize().mul(range.value(ctx)));
    }
}
