package me.antir.abilityframework.builtin.ability3.core.action.motion;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.core.spawn.OwnerLostPolicies;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ProjectileAttachment;
import me.antir.abilityframework.builtin.ability3.component.runtime.Suspension;
import me.antir.abilityframework.builtin.ability3.core.runner.SuspensionOps;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import org.joml.Vector3d;

/**
 * Latches the running construct ({@code ctx.self}) onto the entity it hit — placed in a
 * projectile's OnHitEntity:
 * <pre>{ "Type": "AttachToTarget", "DespawnAfterSeconds": 5 }</pre>
 *
 * <p>The construct stops being a flying projectile (its Motion/Actions/Timeline channels are
 * suspended, so the projectile system does no more sweeps for it) and trails the struck entity
 * at the captured offset until it despawns. A connected shot clears faster than one still in
 * flight, and — being frozen — costs almost nothing per tick.
 */
public class AttachToTargetAction implements Action
{
    public static final BuilderCodec<AttachToTargetAction> CODEC = BuilderCodec.builder(AttachToTargetAction.class, AttachToTargetAction::new)
        .append(new KeyedCodec<>("DespawnAfterSeconds", ScaledFloat.CODEC), (a, v) -> a.despawnAfterSeconds = v, a -> a.despawnAfterSeconds)
        .documentation("Despawn the attached construct this many seconds after it latches on; 0 = ride until its own lifetime ends.").add()
        .build();

    private ScaledFloat despawnAfterSeconds = ScaledFloat.of(0.0f);

    @Override
    public void link(LinkContext ctx)
    {
        despawnAfterSeconds.resolve(ctx, "DespawnAfterSeconds");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.targetCount <= 0) return;
        Ref<EntityStore> target = ctx.targets[0];
        if (target == null || !target.isValid()) return;

        TransformComponent selfTransform = ctx.commandBuffer.getComponent(ctx.self, TransformComponent.getComponentType());
        TransformComponent targetTransform = ctx.commandBuffer.getComponent(target, TransformComponent.getComponentType());
        if (selfTransform == null || targetTransform == null) return;

        Vector3d selfPos = selfTransform.getPosition();
        Vector3d targetPos = targetTransform.getPosition();
        ProjectileAttachment attachment = ctx.commandBuffer.addComponent(ctx.self, ProjectileAttachment.getComponentType());
        attachment.target = target;
        attachment.offsetX = selfPos.x - targetPos.x;
        attachment.offsetY = selfPos.y - targetPos.y;
        attachment.offsetZ = selfPos.z - targetPos.z;
        int tps = ctx.world.getTps();
        float despawn = despawnAfterSeconds.value(ctx);
        attachment.despawnTick = despawn > 0.0f
            ? ctx.world.getTick() + Math.max(1, Math.round(despawn * tps)) : 0;

        // Hand the construct to the attachment system: freeze its flight, collision, pulses and lifetime.
        SuspensionOps.suspend(ctx.commandBuffer, ctx.self,
            Suspension.MOTION | Suspension.ACTIONS | Suspension.TIMELINE, ctx.world.getTick(), tps);

        // Latched constructs ride their new host: don't cascade-despawn with the construct
        // that spawned them (a barrier collapsing shouldn't strip marks off escaped targets).
        Construct construct = ctx.commandBuffer.getComponent(ctx.self, Construct.getComponentType());
        if (construct != null) construct.parentLostPolicy = OwnerLostPolicies.CONTINUE.policyName();
    }
}
