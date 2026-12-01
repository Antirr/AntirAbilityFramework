package me.antir.abilityframework.builtin.ability3.core.action.spawn;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.modules.projectile.component.Projectile;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ProjectileBehavior;
import me.antir.abilityframework.builtin.ability3.component.runtime.Suspension;
import me.antir.abilityframework.builtin.ability3.core.runner.SuspensionOps;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Un-launches a flying construct — the inverse of {@link LaunchConstructAction}. Strips the
 * {@code ProjectileBehavior} (the motion driver the launch attaches) and the engine
 * {@code Projectile} marker off every gathered target, so {@code AbilityProjectileSystem}
 * stops moving it. A dormant {@code FollowLook}/steering behavior revives the instant the
 * projectile component is gone (it bails while one is present), so Pull Orb's launched orb
 * drops straight back into owner-controlled hover right where it was — no projectile motion,
 * no double-steer. The launch's fixed-lifetime despawn is frozen (TIMELINE suspend) so a
 * recaptured orb lives on its reservoir clock instead of vanishing on the launch timer.
 *
 * <p>JSON: {@code {"Type": "StopProjectile"}} — runs on the gathered targets (or Self if none).
 */
public class StopProjectileAction implements Action
{
    public static final BuilderCodec<StopProjectileAction> CODEC =
        BuilderCodec.builder(StopProjectileAction.class, StopProjectileAction::new).build();

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.targetCount == 0)
        {
            stop(ctx, ctx.self);
            return;
        }
        for (int i = 0; i < ctx.targetCount; i++)
            stop(ctx, ctx.targets[i]);
    }

    private void stop(AbilityContext ctx, Ref<EntityStore> target)
    {
        if (target == null || !target.isValid()) return;
        if (ctx.commandBuffer.getComponent(target, ProjectileBehavior.componentType()) == null) return; // not flying

        ctx.commandBuffer.tryRemoveComponent(target, ProjectileBehavior.componentType());
        ctx.commandBuffer.tryRemoveComponent(target, Projectile.getComponentType());
        // Freeze the launch's countdown so the recaptured orb persists on its reservoir instead.
        SuspensionOps.suspend(ctx.commandBuffer, target, Suspension.TIMELINE, ctx.tick(), ctx.tps());
    }
}
