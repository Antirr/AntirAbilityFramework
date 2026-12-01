package me.antir.abilityframework.builtin.ability3.core.action.motion;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.entity.Frozen;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.Marker.PullHold;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.GripOps;
import me.antir.abilityframework.builtin.ability3.component.Marker.GrippedEntity;

/**
 * PROTOTYPE — drops the caster's currently-held {@link GrippedEntity}: unfreezes it (its physics resumes)
 * and clears the grip reference. No search — acts only on the stored entity.
 *
 * <p>Throw-aware: if the linked entity is mid-flight from a controlled throw (it carries a {@link ThrownMotion}),
 * this is a NO-OP — the throw driver owns the entity's Frozen/motion and the grip reference is deliberately kept
 * so the brief post-throw follow move can still find it. That lets the grab channel's OnEnd teardown fire
 * harmlessly on a throw while the reference survives for the follow.
 */
public class ReleaseGripAction implements Action
{
    public static final BuilderCodec<ReleaseGripAction> CODEC =
        BuilderCodec.builder(ReleaseGripAction.class, ReleaseGripAction::new).build();

    public ReleaseGripAction() {}

    @Override
    public void link(LinkContext ctx) {}

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.caster == null || !ctx.caster.isValid()) return;
        GrippedEntity grip = ctx.commandBuffer.getComponent(ctx.caster, GrippedEntity.getComponentType());
        if (grip == null) return;

        // Mid-throw: the throw driver owns the entity (Frozen/motion) and the follow still needs the
        // reference — leave both. Checked via the explicit grip.thrown flag, NOT by reading a ThrownMotion
        // that was staged this same tick (that add isn't visible via getComponent yet).
        if (grip.thrown) return;

        Ref<EntityStore> victim = grip.entity;
        if (victim != null && victim.isValid())
        {
            GripOps.stopLane(ctx, victim, "Held");           // stop the hold so it doesn't re-grab
            ctx.commandBuffer.tryRemoveComponent(victim, Frozen.getComponentType());
            // Clear the hold's pin session too, or PinFollowSystem keeps driving the victim
            // against its resumed physics for the stamp's grace window.
            ctx.commandBuffer.tryRemoveComponent(victim, PullHold.getComponentType());
        }

        grip.entity = null;
        ctx.commandBuffer.tryRemoveComponent(ctx.caster, GrippedEntity.getComponentType());
    }
}
