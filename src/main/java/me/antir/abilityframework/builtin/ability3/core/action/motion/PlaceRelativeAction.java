package me.antir.abilityframework.builtin.ability3.core.action.motion;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.util.Kinematics;
import org.joml.Vector3d;

/**
 * Teleports the target(s) to a point relative to the caster's facing frame — {@code Forward} along the
 * caster's horizontal look, {@code Right} to the side, {@code Up} off the feet. Used to "wind up" a
 * held (Frozen) victim behind/beside the grabber just before a throw, so the launch starts over the
 * shoulder rather than dead-centre in front. A hard set, so pair it with a Frozen target (else the
 * entity's physics fights the placement).
 *
 * <pre>{ "Type": "PlaceRelative", "Forward": -1.0, "Right": 0.6, "Up": 1.4, "Target": "Targets" }</pre>
 */
public class PlaceRelativeAction implements Action
{
    public static final BuilderCodec<PlaceRelativeAction> CODEC = BuilderCodec.builder(PlaceRelativeAction.class, PlaceRelativeAction::new)
        .append(new KeyedCodec<>("Forward", ScaledFloat.CODEC), (a, v) -> a.forward = v, a -> a.forward)
        .documentation("Blocks along the caster's horizontal look (negative = behind).").add()
        .append(new KeyedCodec<>("Right", ScaledFloat.CODEC), (a, v) -> a.right = v, a -> a.right)
        .documentation("Blocks to the caster's right (negative = left).").add()
        .append(new KeyedCodec<>("Up", ScaledFloat.CODEC), (a, v) -> a.up = v, a -> a.up)
        .documentation("Blocks above the caster's feet.").add()
        .append(new KeyedCodec<>("Target", Anchor.CODEC), (a, v) -> a.target = v != null ? v : Anchor.Targets, a -> a.target).add()
        .build();

    private ScaledFloat forward = ScaledFloat.of(0.0f);
    private ScaledFloat right = ScaledFloat.of(0.0f);
    private ScaledFloat up = ScaledFloat.of(0.0f);
    private Anchor target = Anchor.Targets;

    public PlaceRelativeAction() {}

    public PlaceRelativeAction forward(float forward) { this.forward = ScaledFloat.of(forward); return this; }
    public PlaceRelativeAction right(float right) { this.right = ScaledFloat.of(right); return this; }
    public PlaceRelativeAction up(float up) { this.up = ScaledFloat.of(up); return this; }
    public PlaceRelativeAction target(Anchor target) { this.target = target != null ? target : Anchor.Targets; return this; }

    @Override
    public void link(LinkContext ctx)
    {
        forward.resolve(ctx, "Forward");
        right.resolve(ctx, "Right");
        up.resolve(ctx, "Up");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.caster == null || !ctx.caster.isValid()) return;
        HeadRotation head = ctx.store.getComponent(ctx.caster, HeadRotation.getComponentType());
        TransformComponent casterTransform = ctx.store.getComponent(ctx.caster, TransformComponent.getComponentType());
        if (head == null || casterTransform == null) return;

        Kinematics.LevelBasis basis = Kinematics.LevelBasis.of(new Vector3d(head.getDirection()));

        float forwardV = forward.value(ctx);
        float rightV = right.value(ctx);
        Vector3d feet = casterTransform.getPosition();
        Vector3d pos = new Vector3d(feet).add(
            basis.fwdX() * forwardV + basis.rightX() * rightV,
            up.value(ctx),
            basis.fwdZ() * forwardV + basis.rightZ() * rightV);

        switch (target)
        {
            case Caster -> place(ctx, ctx.caster, pos);
            case Self -> place(ctx, ctx.self, pos);
            case Targets ->
            {
                for (int i = 0; i < ctx.targetCount; i++) place(ctx, ctx.targets[i], pos);
            }
        }
    }

    private void place(AbilityContext ctx, Ref<EntityStore> entity, Vector3d pos)
    {
        if (entity == null || !entity.isValid() || AbilityContext.sameEntity(ctx.caster, entity)) return;
        TransformComponent transform = ctx.store.getComponent(entity, TransformComponent.getComponentType());
        if (transform != null) transform.setPosition(new Vector3d(pos));
    }
}
