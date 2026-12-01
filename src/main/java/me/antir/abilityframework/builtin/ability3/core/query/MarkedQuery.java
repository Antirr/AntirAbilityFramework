package me.antir.abilityframework.builtin.ability3.core.query;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.TargetUtil;
import me.antir.abilityframework.builtin.ability3.component.Marker.MarkQueries;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import org.joml.Vector3d;
import org.joml.Vector4d;

import java.util.List;
import java.util.UUID;

/**
 * Targets an entity the caster has MARKED — reusing the generic marker system ({@code MarkTarget} writes a
 * marker from the caster; this reads it back). Scans {@code Radius} blocks around the caster and picks the
 * nearest entity still carrying a non-expired mark from the caster, so a "teleport to something I just hit"
 * ability works by having a melee move {@code MarkTarget} its victims and this teleport chase one.
 *
 * <p>{@code All:false} (default) emits just the nearest; {@code All:true} emits every marked entity in range.
 *
 * <pre>{ "Type": "Marked", "Radius": 20 }</pre>
 */
public class MarkedQuery implements TargetQuery
{
    public static final BuilderCodec<MarkedQuery> CODEC = BuilderCodec.builder(MarkedQuery.class, MarkedQuery::new)
        .append(new KeyedCodec<>("Radius", ScaledFloat.CODEC), (a, v) -> a.radius = v, a -> a.radius)
        .documentation("Search radius around the caster for marked entities (default 20).").add()
        .<Boolean>append(new KeyedCodec<>("All", Codec.BOOLEAN), (a, v) -> a.all = v != null && v, a -> a.all)
        .documentation("Emit every marked entity in range instead of just the nearest (default false).").add()
        .build();

    private ScaledFloat radius = ScaledFloat.of(20.0f);
    private boolean all = false;

    public MarkedQuery() {}

    @Override
    public void link(LinkContext ctx)
    {
        radius.resolve(ctx, "Radius");
    }

    @Override
    public void gather(AbilityContext ctx)
    {
        if (ctx.caster == null || !ctx.caster.isValid()) return;
        UUIDComponent casterUuid = ctx.commandBuffer.getComponent(ctx.caster, UUIDComponent.getComponentType());
        TransformComponent casterTransform = ctx.store.getComponent(ctx.caster, TransformComponent.getComponentType());
        if (casterUuid == null || casterTransform == null) return;
        UUID owner = casterUuid.getUuid();
        long tick = ctx.tick();

        Vector3d origin = new Vector3d(casterTransform.getPosition());
        List<Ref<EntityStore>> nearby = TargetUtil.getAllEntitiesInSphere(origin, radius.value(ctx), ctx.store);

        Ref<EntityStore> best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (Ref<EntityStore> other : nearby)
        {
            if (other == null || !other.isValid() || AbilityContext.sameEntity(other, ctx.caster)) continue;
            if (!MarkQueries.markedBy(ctx.commandBuffer, other, owner, tick)) continue;

            if (all)
            {
                emit(ctx, other);
                continue;
            }
            TransformComponent t = ctx.store.getComponent(other, TransformComponent.getComponentType());
            if (t == null) continue;
            double d = origin.distanceSquared(t.getPosition());
            if (d < bestDistSq) { bestDistSq = d; best = other; }
        }
        if (!all && best != null) emit(ctx, best);
    }

    private static void emit(AbilityContext ctx, Ref<EntityStore> entity)
    {
        TransformComponent t = ctx.store.getComponent(entity, TransformComponent.getComponentType());
        Vector3d p = t != null ? new Vector3d(t.getPosition()) : new Vector3d();
        ctx.addTarget(entity, new Vector4d(p.x, p.y, p.z, 0.0));
    }
}
