package me.antir.abilityframework.builtin.ability3.core.query;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.ConstructFilter;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.debug.AbilityDebug;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import org.joml.Vector3d;

/**
 * All entities within a (level-scaled) radius of {@code ctx.self}, via the engine's
 * spatial KD-trees: {"Type": "Sphere", "Radius": [2, 2, 2.5]}.
 *
 * <p>Anchoring on {@code ctx.self} (not the caster) is what makes construct-driven
 * lists work: a projectile's OnHitEntity sphere gathers around the impact point, an
 * Area pulse around the area — while a plain cast still gathers around the caster,
 * since self == caster there (see {@link AbilityContext#self}).
 */
public class SphereQuery implements TargetQuery
{
    public static final BuilderCodec<SphereQuery> CODEC = BuilderCodec.builder(SphereQuery.class, SphereQuery::new)
        .append(new KeyedCodec<>("Radius", ScaledFloat.CODEC, true), (q, v) -> q.radius = v, q -> q.radius).add()
        .append(new KeyedCodec<>("IncludeSelf", Codec.BOOLEAN), (q, v) -> q.includeSelf = v, q -> q.includeSelf).add()
        .append(new KeyedCodec<>("Filter", ConstructFilter.CODEC), (q, v) -> q.filter = v, q -> q.filter).add()
        .append(new KeyedCodec<>("Scope", EntityScan.Scope.CODEC), (q, v) -> q.scope = v, q -> q.scope)
        .documentation("Which spatial set to gather: Tangible (players+mobs, default), Items, or All.").add()
        .build();

    private ScaledFloat radius = ScaledFloat.of(3.0f);
    private boolean includeSelf;
    private ConstructFilter filter;
    private EntityScan.Scope scope = EntityScan.Scope.Tangible;

    public SphereQuery() {}

    public SphereQuery(ScaledFloat radius, boolean includeSelf)
    {
        this.radius = radius;
        this.includeSelf = includeSelf;
    }

    /** Code-authoring: attach a {@link ConstructFilter} (RequireData / OwnedByCaster / Group …). */
    public SphereQuery filter(ConstructFilter filter) { this.filter = filter; return this; }

    @Override
    public void link(LinkContext ctx)
    {
        radius.resolve(ctx, "Radius");
        radius.validateRange(ctx, "Radius", 0.0f, 256.0f);
    }

    @Override
    public void gather(AbilityContext ctx)
    {
        Vector3d center = anchorPosition(ctx);
        if (center == null) return;
        float r = ctx.scaled(radius);
        if (AbilityDebug.enabled()) AbilityDebug.sphere(ctx.world, center, r);
        EntityScan.nearby(ctx.commandBuffer, center, r, scope,
            target -> ctx.addTarget(target, null),
            target -> accept(ctx, target));
    }

    /** {@code ctx.self}'s eye position (plain transform position for model-less anchors). */
    private static Vector3d anchorPosition(AbilityContext ctx)
    {
        TransformComponent transform = ctx.commandBuffer.getComponent(ctx.self, TransformComponent.getComponentType());
        if (transform == null) return null;
        Vector3d position = new Vector3d(transform.getPosition());
        ModelComponent model = ctx.commandBuffer.getComponent(ctx.self, ModelComponent.getComponentType());
        if (model != null) position.add(0.0, model.getModel().getEyeHeight(ctx.self, ctx.commandBuffer), 0.0);
        return position;
    }

    private boolean accept(AbilityContext ctx, Ref<EntityStore> target)
    {
        if (!includeSelf && AbilityContext.sameEntity(target, ctx.caster)) return false;
        // The gathering construct never targets itself (it sits at the sphere's center).
        if (!AbilityContext.sameEntity(ctx.self, ctx.caster) && AbilityContext.sameEntity(target, ctx.self)) return false;
        return filter == null || filter.test(ctx, target);
    }
}
