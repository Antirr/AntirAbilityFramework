package me.antir.abilityframework.builtin.ability3.core.query;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.component.Marker.GrippedEntity;
import me.antir.abilityframework.builtin.ability3.component.Marker.ThrownMotion;
import org.joml.Vector3d;
import org.joml.Vector4d;

/**
 * Targets the single entity the caster is telekinetically linked to — the {@link GrippedEntity} the grab
 * stored and the throw keeps around for its brief follow-up window — reusing the same reference across
 * moves the way the grab already does. The emitted hit location is the point to act on: while the entity
 * is still airborne from a controlled throw it is led {@code Lead} blocks ahead along the flight vector
 * (so a straight-up throw yields a point above it, a flat throw a point out in front), otherwise it is the
 * entity's own position. Feed it to a generic {@code Blink}/teleport to reappear ahead of a thrown entity,
 * or to any action that consumes a target point.
 *
 * <pre>{ "Type": "Gripped", "Lead": 3.0, "Up": 0.0 }</pre>
 */
public class GrippedQuery implements TargetQuery
{
    public static final BuilderCodec<GrippedQuery> CODEC = BuilderCodec.builder(GrippedQuery.class, GrippedQuery::new)
        .append(new KeyedCodec<>("Lead", ScaledFloat.CODEC), (a, v) -> a.lead = v, a -> a.lead)
        .documentation("Blocks to lead the point ahead of the entity along its flight vector while airborne (default 3; 0 = its own position).").add()
        .append(new KeyedCodec<>("Up", ScaledFloat.CODEC), (a, v) -> a.up = v, a -> a.up)
        .documentation("Extra height added to the point (default 0).").add()
        .<Boolean>append(new KeyedCodec<>("ThrownOnly", Codec.BOOLEAN), (a, v) -> a.thrownOnly = v == null || v, a -> a.thrownOnly)
        .documentation("Only match while the link is a fresh throw (within its follow window); default true. The follow uses this.").add()
        .<Boolean>append(new KeyedCodec<>("Consume", Codec.BOOLEAN), (a, v) -> a.consume = v != null && v, a -> a.consume)
        .documentation("On a match, spend the throw-follow (clears the one-shot) so it can't fire again until the next throw (default false).").add()
        .build();

    private ScaledFloat lead = ScaledFloat.of(3.0f);
    private ScaledFloat up = ScaledFloat.of(0.0f);
    private boolean thrownOnly = true;
    private boolean consume = false;

    public GrippedQuery() {}

    @Override
    public void link(LinkContext ctx)
    {
        lead.resolve(ctx, "Lead");
        up.resolve(ctx, "Up");
    }

    @Override
    public void gather(AbilityContext ctx)
    {
        if (ctx.caster == null || !ctx.caster.isValid()) return;
        GrippedEntity grip = ctx.commandBuffer.getComponent(ctx.caster, GrippedEntity.getComponentType());
        if (grip == null || grip.entity == null || !grip.entity.isValid()) return;

        // Follow gate: only a fresh throw, once. Expired window or an already-spent follow → no target.
        if (thrownOnly && (!grip.thrown || (grip.throwExpireTick > 0 && ctx.tick() > grip.throwExpireTick))) return;

        Ref<EntityStore> victim = grip.entity;

        TransformComponent transform = ctx.store.getComponent(victim, TransformComponent.getComponentType());
        if (transform == null) return;

        Vector3d point = new Vector3d(transform.getPosition());
        ThrownMotion motion = ctx.commandBuffer.getComponent(victim, ThrownMotion.getComponentType());
        float lead = this.lead.value(ctx);
        if (lead != 0.0f && motion != null && motion.velocity.lengthSquared() > 1.0e-6)
            point.fma(lead, new Vector3d(motion.velocity).normalize());
        point.y += up.value(ctx);

        ctx.addTarget(victim, new Vector4d(point.x, point.y, point.z, 0.0));

        // One-shot follow: spend it so a second cast (or a late one) finds nothing until the next throw.
        if (consume) grip.thrown = false;
    }
}
