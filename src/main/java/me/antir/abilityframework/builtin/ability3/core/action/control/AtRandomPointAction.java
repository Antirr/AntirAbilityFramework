package me.antir.abilityframework.builtin.ability3.core.action.control;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import org.joml.Vector3d;

/**
 * Runs its child actions at {@code Count} random points within {@code Radius} of the
 * anchor (self, or an enclosing origin override), one point per iteration. The point is
 * published through {@link AbilityContext#originOverride}, so every self-anchored child
 * (DestroyBlocks, SpawnParticle, ...) lands at the <em>same</em> rolled spot — e.g. a
 * cut and its slash VFX co-located, without baking either into the other.
 *
 * <pre>{ "Type": "AtRandomPoint", "Radius": 26, "Count": 2, "Actions": [ ... ] }</pre>
 */
public class AtRandomPointAction implements Action
{
    public static final BuilderCodec<AtRandomPointAction> CODEC = BuilderCodec.builder(AtRandomPointAction.class, AtRandomPointAction::new)
        .append(new KeyedCodec<>("Radius", ScaledFloat.CODEC, true), (a, v) -> a.radius = v, a -> a.radius)
        .documentation("Horizontal radius around the anchor the point is drawn within (uniform over the disk).").add()
        .append(new KeyedCodec<>("VerticalRadius", ScaledFloat.CODEC), (a, v) -> a.verticalRadius = v, a -> a.verticalRadius)
        .documentation("Optional ± vertical jitter on the point; 0 (default) keeps the anchor's height.").add()
        .append(new KeyedCodec<>("Count", ScaledFloat.CODEC), (a, v) -> a.count = v, a -> a.count)
        .documentation("How many random points to run the actions at per execution (default 1).").add()
        .append(new KeyedCodec<>("Actions", ActionList.CODEC), (a, v) -> a.actions = v, a -> a.actions).add()
        .build();

    private ScaledFloat radius = ScaledFloat.of(0.0f);
    private ScaledFloat verticalRadius = ScaledFloat.of(0.0f);
    private ScaledFloat count = ScaledFloat.of(1.0f);
    private ActionList actions = ActionList.EMPTY;

    @Override
    public void link(LinkContext ctx)
    {
        radius.resolve(ctx, "Radius");
        verticalRadius.resolve(ctx, "VerticalRadius");
        count.resolve(ctx, "Count");
        count.validateRange(ctx, "Count", 1.0f, 64.0f);
        actions.link(ctx, "Actions");
    }

    @Override
    public void compileChildren(ProgramBuilder builder)
    {
        actions.compile(builder);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (actions.isEmpty()) return;

        Vector3d base;
        if (ctx.originOverride != null) base = new Vector3d(ctx.originOverride);
        else
        {
            TransformComponent transform = ctx.commandBuffer.getComponent(ctx.self, TransformComponent.getComponentType());
            if (transform == null) return;
            base = new Vector3d(transform.getPosition());
        }

        int n = Math.max(1, Math.round(ctx.scaled(count)));
        Vector3d saved = ctx.originOverride;
        try
        {
            for (int i = 0; i < n; i++)
            {
                double angle = ctx.rng.nextFloat() * Math.PI * 2.0;
                double distance = Math.sqrt(ctx.rng.nextFloat()) * radius.value(ctx);
                float vr = verticalRadius.value(ctx);
                double vy = vr > 0.0f ? (ctx.rng.nextFloat() * 2.0 - 1.0) * vr : 0.0;
                ctx.originOverride = new Vector3d(base.x + Math.cos(angle) * distance, base.y + vy, base.z + Math.sin(angle) * distance);
                actions.run(ctx);
            }
        }
        finally
        {
            ctx.originOverride = saved;
        }
    }
}
