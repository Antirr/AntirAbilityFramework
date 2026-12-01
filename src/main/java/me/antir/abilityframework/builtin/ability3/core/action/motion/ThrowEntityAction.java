package me.antir.abilityframework.builtin.ability3.core.action.motion;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.ChangeVelocityType;
import com.hypixel.hytale.server.core.entity.Frozen;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.Marker.PullHold;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.GripOps;
import me.antir.abilityframework.builtin.ability3.component.Marker.GrippedEntity;
import me.antir.abilityframework.builtin.ability3.component.Marker.ThrownMotion;
import me.antir.abilityframework.builtin.ability3.util.Kinematics;
import org.joml.Vector3d;

/**
 * PROTOTYPE — our OWN controlled throw (the alternative to the engine-knockback {@link ApplyVelocityAction}
 * throw). Instead of handing the victim to engine physics, it wind-ups the (still-{@code Frozen}) victim to a
 * launch point behind/beside the grabber, seeds a {@link ThrownMotion} with a chosen speed + low gravity, and
 * lets {@code ThrownMotionSystem} fly it: a small launch arc then a near-straight, gameplay-friendly cruise,
 * facing along travel, dealing impact damage where it lands. Facing/animation polish is left to separate
 * actions layered alongside this one.
 *
 * <p>Acts ONLY on the caster's currently-held {@link GrippedEntity} — no target search — so the throw's
 * sole job is launching that one entity, and it clears the grip afterwards. The launch SIDE (left/right)
 * comes from the grip's stored side, so the entity leaves the same shoulder it was held on.
 *
 * <p>Wind-up (in the grabber's frame): {@code Back} pulls the launch point behind the shoulder, {@code Side}
 * to that shoulder, {@code StartHeight} up off the feet. Flight: {@code Speed} along the grabber's full look
 * plus {@code LaunchUp} straight up, arced by {@code Gravity} (low = mostly straight).
 *
 * <pre>{ "Type": "ThrowEntity", "Speed": 22, "LaunchUp": 6, "Gravity": 7, "Damage": 6,
 *   "Back": 1.0, "Side": 0.6, "StartHeight": 1.4 }</pre>
 */
public class ThrowEntityAction implements Action
{
    public static final BuilderCodec<ThrowEntityAction> CODEC = BuilderCodec.builder(ThrowEntityAction.class, ThrowEntityAction::new)
        .append(new KeyedCodec<>("Speed", ScaledFloat.CODEC), (a, v) -> a.speed = v, a -> a.speed)
        .documentation("Forward speed along the grabber's look, blocks/second (default 22).").add()
        .append(new KeyedCodec<>("LaunchUp", ScaledFloat.CODEC), (a, v) -> a.launchUp = v, a -> a.launchUp)
        .documentation("Extra straight-up launch speed for the starting arc, blocks/second (default 6).").add()
        .append(new KeyedCodec<>("Gravity", ScaledFloat.CODEC), (a, v) -> a.gravity = v, a -> a.gravity)
        .documentation("Downward accel, blocks/second² — low keeps the cruise straight (default 7).").add()
        .append(new KeyedCodec<>("Damage", ScaledFloat.CODEC), (a, v) -> a.damage = v, a -> a.damage)
        .documentation("Impact damage on landing, to the victim and anything it lands on (default 6).").add()
        .append(new KeyedCodec<>("Back", ScaledFloat.CODEC), (a, v) -> a.back = v, a -> a.back)
        .documentation("Wind-up: blocks to pull the launch point behind the grabber (default 1.0).").add()
        .append(new KeyedCodec<>("Side", ScaledFloat.CODEC), (a, v) -> a.side = v, a -> a.side)
        .documentation("Wind-up: blocks to offset the launch point to the grabber's right (negative = left; default 0.6).").add()
        .append(new KeyedCodec<>("StartHeight", ScaledFloat.CODEC), (a, v) -> a.startHeight = v, a -> a.startHeight)
        .documentation("Wind-up: launch-point height above the grabber's feet (default 1.4).").add()
        .append(new KeyedCodec<>("Spin", ScaledFloat.CODEC), (a, v) -> a.spin = v, a -> a.spin)
        .documentation("Tumble spin, degrees/second (default 0 = none, just faces travel).").add()
        .append(new KeyedCodec<>("MaxSeconds", ScaledFloat.CODEC), (a, v) -> a.maxSeconds = v, a -> a.maxSeconds)
        .documentation("Safety cap on flight time before it ends even without an impact (default 5).").add()
        .append(new KeyedCodec<>("KnockForward", ScaledFloat.CODEC), (a, v) -> a.knockForward = v, a -> a.knockForward)
        .documentation("PLAYER victims only: forward knockback magnitude (client-sim throw, engine-scaled; default 6).").add()
        .append(new KeyedCodec<>("KnockUp", ScaledFloat.CODEC), (a, v) -> a.knockUp = v, a -> a.knockUp)
        .documentation("PLAYER victims only: upward knockback magnitude (default 3).").add()
        .append(new KeyedCodec<>("FollowWindow", ScaledFloat.CODEC), (a, v) -> a.followWindow = v, a -> a.followWindow)
        .documentation("Seconds after the throw a throw-follow may chase this entity, once (default 4; 0 = no follow).").add()
        .build();

    private ScaledFloat speed = ScaledFloat.of(22.0f);
    private ScaledFloat launchUp = ScaledFloat.of(6.0f);
    private ScaledFloat gravity = ScaledFloat.of(7.0f);
    private ScaledFloat damage = ScaledFloat.of(6.0f);
    private ScaledFloat back = ScaledFloat.of(1.0f);
    private ScaledFloat side = ScaledFloat.of(0.6f);
    private ScaledFloat startHeight = ScaledFloat.of(1.4f);
    private ScaledFloat spin = ScaledFloat.of(0.0f);
    private ScaledFloat maxSeconds = ScaledFloat.of(5.0f);
    private ScaledFloat knockForward = ScaledFloat.of(6.0f);
    private ScaledFloat knockUp = ScaledFloat.of(3.0f);
    private ScaledFloat followWindow = ScaledFloat.of(4.0f);

    public ThrowEntityAction() {}

    public ThrowEntityAction speed(float speed) { this.speed = ScaledFloat.of(speed); return this; }
    public ThrowEntityAction launchUp(float launchUp) { this.launchUp = ScaledFloat.of(launchUp); return this; }
    public ThrowEntityAction gravity(float gravity) { this.gravity = ScaledFloat.of(gravity); return this; }
    public ThrowEntityAction damage(float damage) { this.damage = ScaledFloat.of(damage); return this; }
    public ThrowEntityAction back(float back) { this.back = ScaledFloat.of(back); return this; }
    public ThrowEntityAction side(float side) { this.side = ScaledFloat.of(side); return this; }
    public ThrowEntityAction startHeight(float startHeight) { this.startHeight = ScaledFloat.of(startHeight); return this; }
    public ThrowEntityAction spin(float spin) { this.spin = ScaledFloat.of(spin); return this; }

    @Override
    public void link(LinkContext ctx)
    {
        speed.resolve(ctx, "Speed");
        launchUp.resolve(ctx, "LaunchUp");
        gravity.resolve(ctx, "Gravity");
        damage.resolve(ctx, "Damage");
        back.resolve(ctx, "Back");
        side.resolve(ctx, "Side");
        startHeight.resolve(ctx, "StartHeight");
        spin.resolve(ctx, "Spin");
        maxSeconds.resolve(ctx, "MaxSeconds");
        knockForward.resolve(ctx, "KnockForward");
        knockUp.resolve(ctx, "KnockUp");
        followWindow.resolve(ctx, "FollowWindow");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.caster == null || !ctx.caster.isValid()) return;

        // Act only on the held entity — no search. The throw's whole job is to launch this one.
        GrippedEntity grip = ctx.commandBuffer.getComponent(ctx.caster, GrippedEntity.getComponentType());
        if (grip == null || grip.entity == null || !grip.entity.isValid()) return;
        Ref<EntityStore> victim = grip.entity;
        if (AbilityContext.sameEntity(ctx.caster, victim)) return;

        // Already launched: the grip reference is deliberately KEPT after a throw so a follow move can
        // chase the entity, so a second Throw press (a move bar that never handed itself back, a double
        // click inside the cooldown) still finds a valid victim here. Re-launching it would stage a
        // SECOND ThrownMotion add on the same entity and the buffer consume would throw
        // "Entity already contains component type" on the world thread. One grip, one throw.
        if (grip.thrown) return;
        if (ctx.commandBuffer.getComponent(victim, ThrownMotion.getComponentType()) != null) return;

        HeadRotation head = ctx.store.getComponent(ctx.caster, HeadRotation.getComponentType());
        TransformComponent casterTransform = ctx.store.getComponent(ctx.caster, TransformComponent.getComponentType());
        TransformComponent victimTransform = ctx.store.getComponent(victim, TransformComponent.getComponentType());
        if (head == null || casterTransform == null || victimTransform == null) return;

        // Stop the hold FIRST so HoldInFront stops re-positioning (re-grabbing) the entity —
        // otherwise the still-live Held channel fights the throw and snaps it back to the grab.
        GripOps.stopLane(ctx, victim, "Held");

        Vector3d look = new Vector3d(head.getDirection());
        if (look.lengthSquared() < 1.0e-9) look.set(0.0, 0.0, 1.0);
        look.normalize();

        int tps = Math.max(1, ctx.store.getExternalData().getWorld().getTps());
        float followWindowV = followWindow.value(ctx);
        long followExpire = followWindowV > 0.0f ? ctx.tick() + Math.round(followWindowV * tps) : 0L;

        // Player victim: a server setPosition never propagates (client-authoritative), so throw it through
        // the engine knockback channel — the client + engine gravity fly the arc and apply fall damage for
        // free. We still seed a clientDriven ThrownMotion as a marker so a throw-tech can find & cancel it.
        if (ctx.store.getComponent(victim, PlayerRef.getComponentType()) != null)
        {
            float knockForwardV = knockForward.value(ctx);
            Kinematics.knockback(ctx, victim,
                new Vector3d(look.x * knockForwardV, look.y * knockForwardV + knockUp.value(ctx), look.z * knockForwardV),
                ChangeVelocityType.Set);

            // putComponent, not addComponent: put replaces an existing column value instead of throwing
            // "Entity already contains component type" at consume. The guards above catch the ordinary
            // double-throw, but a stage made THIS tick by another caster is invisible to getComponent —
            // only put is safe against that, and a fresh marker is exactly what a re-throw would want.
            ThrownMotion marker = new ThrownMotion();
            marker.clientDriven = true;
            marker.thrower = ctx.caster;
            marker.impactDamage = damage.value(ctx); // the driver observes the client motion and applies this on a wall hit
            marker.maxTicks = Math.max(1, Math.round(maxSeconds.value(ctx) * tps));
            ctx.commandBuffer.putComponent(victim, ThrownMotion.getComponentType(), marker);
            grip.thrown = true; // reference kept for the follow; ReleaseGrip must not clear it now
            grip.throwExpireTick = followExpire;
            return;
        }

        // Grabber-frame horizontal basis for the wind-up offset.
        Kinematics.LevelBasis basis = Kinematics.LevelBasis.of(look);

        // Launch from the shoulder the entity was held on (grip.side: -1 left, +1 right).
        double sideSigned = side.value(ctx) * grip.side;
        double backV = back.value(ctx);
        Vector3d casterFeet = casterTransform.getPosition();
        Vector3d launchPos = new Vector3d(casterFeet).add(
            -basis.fwdX() * backV + basis.rightX() * sideSigned,
            startHeight.value(ctx),
            -basis.fwdZ() * backV + basis.rightZ() * sideSigned);
        victimTransform.setPosition(launchPos);

        // Seed the controlled flight and keep it Frozen so ThrownMotionSystem owns the motion
        // (the grip's OnEnd may fire Freeze:false on release — the driver re-ensures Frozen each tick).
        // The hold's pin session must go NOW, or PinFollowSystem would yank the victim back to the
        // shoulder anchor for the stamp's grace window and eat the launch.
        ctx.commandBuffer.tryRemoveComponent(victim, PullHold.getComponentType());
        ctx.commandBuffer.ensureComponent(victim, Frozen.getComponentType());
        float speedV = speed.value(ctx);
        ThrownMotion motion = new ThrownMotion(); // put, not add — see the clientDriven branch above
        motion.velocity.set(look.x * speedV, look.y * speedV + launchUp.value(ctx), look.z * speedV);
        motion.gravity = gravity.value(ctx);
        motion.thrower = ctx.caster;
        motion.impactDamage = damage.value(ctx);
        motion.spinPerSecond = spin.value(ctx);
        motion.faceVelocity = true;
        motion.maxTicks = Math.max(1, Math.round(maxSeconds.value(ctx) * tps));
        ctx.commandBuffer.putComponent(victim, ThrownMotion.getComponentType(), motion);
        grip.thrown = true; // reference kept for the follow; ReleaseGrip must not clear it now
        grip.throwExpireTick = followExpire;

        // Keep the grip reference on the caster (grip.entity stays = victim). The ThrownMotion driver owns
        // the entity's motion from here, but the same reference the grab picked up now points at the thrown
        // entity, so a brief follow-up move (bound by a short post-throw Channel) can teleport ahead of it
        // via the Gripped query — no separate throw-tracking component needed. ReleaseGrip is throw-aware
        // (it won't unfreeze/clear a victim mid-flight), so the grip channel's teardown leaves this intact.
    }
}
