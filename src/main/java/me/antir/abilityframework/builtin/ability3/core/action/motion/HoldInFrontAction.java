package me.antir.abilityframework.builtin.ability3.core.action.motion;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.protocol.ChangeVelocityType;
import com.hypixel.hytale.server.core.entity.knockback.KnockbackComponent;
import me.antir.abilityframework.builtin.ability3.component.Marker.GrippedEntity;
import me.antir.abilityframework.builtin.ability3.component.Marker.PullHold;
import com.hypixel.hytale.server.core.modules.entity.component.BoundingBox;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.util.Kinematics;
import org.joml.Vector3d;

/**
 * The telekinetic carry (grab hold): each tick, pulls {@code ctx.self} (the grabbed
 * victim) toward a point a fixed {@code Distance} in front of {@code ctx.caster} (the
 * grabber) along the grabber's eye look — so the victim follows wherever the grabber
 * aims. Intended for the {@code OnTick} of a victim-side {@code Held} channel (which wakes
 * with caster = grabber, self = victim); pair it with a movement-disabling effect
 * (AAF_Grabbed) so the victim can't walk out of the pull.
 *
 * <p>How the victim is moved depends on whether it is a player, because the two entity
 * kinds are simulated on different sides of the wire:
 * <ul>
 *   <li><b>Player victim</b> — player movement is client-simulated, so the server can't
 *   authoritatively set a player's position; the pull rides the engine knockback path
 *   ({@link KnockbackComponent} Set), the same server→client velocity injection the throw
 *   uses. Because AAF_Grabbed disables the victim's own movement input, the injected
 *   velocity is uncontested and the victim glides to the hold point (a soft spring: the
 *   velocity is the remaining offset × {@code Gain}, clamped to {@code MaxSpeed}).</li>
 *   <li><b>Non-player victim</b> (mob / NPC) — {@link Frozen} it (the builder-entity-tool
 *   trick): a Frozen NPC's whole role tick is skipped, so it stops steering / falling and its
 *   {@code MotionController} no longer owns its position — a plain {@code setPosition} then
 *   holds it dead still, exactly at the hold point, with nothing to fight it. The grip's OnEnd
 *   must unfreeze (via a {@code Freeze:false} action) so the entity's physics resumes and a
 *   throw velocity can launch it. {@code Gain}/{@code MaxSpeed} apply to the player spring
 *   only.</li>
 * </ul>
 *
 * <pre>{ "Type": "HoldInFront", "Distance": 3.0, "Gain": 0.5, "MaxSpeed": 2.0 }</pre>
 */
public class HoldInFrontAction implements Action
{
    public static final BuilderCodec<HoldInFrontAction> CODEC = BuilderCodec.builder(HoldInFrontAction.class, HoldInFrontAction::new)
        .append(new KeyedCodec<>("Distance", ScaledFloat.CODEC), (a, v) -> a.distance = v, a -> a.distance)
        .documentation("Blocks in front of the grabber's eye to hold the victim (default 3).").add()
        .append(new KeyedCodec<>("Gain", ScaledFloat.CODEC), (a, v) -> a.gain = v, a -> a.gain)
        .documentation("Fraction of the remaining offset applied as velocity each tick (spring stiffness; default 0.5).").add()
        .append(new KeyedCodec<>("MaxSpeed", ScaledFloat.CODEC), (a, v) -> a.maxSpeed = v, a -> a.maxSpeed)
        .documentation("Player victims only: velocity magnitude cap for the knockback spring (default 2.0).").add()
        .append(new KeyedCodec<>("HoldHeight", ScaledFloat.CODEC), (a, v) -> a.holdHeight = v, a -> a.holdHeight)
        .documentation("Non-player victims: height above the grabber's feet the entity is centred on, i.e. arm level (default 1.0).").add()
        .append(new KeyedCodec<>("SideOffset", ScaledFloat.CODEC), (a, v) -> a.sideOffset = v, a -> a.sideOffset)
        .documentation("Non-player victims: blocks to the grabbed shoulder (uses the grip's random left/right side; 0 = centred; default 0.5).").add()
        .append(new KeyedCodec<>("Trail", ScaledFloat.CODEC), (a, v) -> a.trail = v, a -> a.trail)
        .documentation("Non-player victims: exponential trailing rate of the pin session; default 0 = rigid at the hold point (the grab).").add()
        .build();

    private ScaledFloat distance = ScaledFloat.of(3.0f);
    private ScaledFloat gain = ScaledFloat.of(0.5f);
    private ScaledFloat maxSpeed = ScaledFloat.of(2.0f);
    private ScaledFloat holdHeight = ScaledFloat.of(1.0f);
    private ScaledFloat sideOffset = ScaledFloat.of(0.5f);
    private ScaledFloat trail = ScaledFloat.of(0.0f);

    public HoldInFrontAction() {}

    /** Code-authoring: {@code new HoldInFrontAction(3.0f).gain(0.5f).maxSpeed(2.5f)}. */
    public HoldInFrontAction(float distance) { this.distance = ScaledFloat.of(distance); }

    public HoldInFrontAction gain(float gain) { this.gain = ScaledFloat.of(gain); return this; }
    public HoldInFrontAction maxSpeed(float maxSpeed) { this.maxSpeed = ScaledFloat.of(maxSpeed); return this; }
    public HoldInFrontAction holdHeight(float holdHeight) { this.holdHeight = ScaledFloat.of(holdHeight); return this; }
    public HoldInFrontAction sideOffset(float sideOffset) { this.sideOffset = ScaledFloat.of(sideOffset); return this; }

    @Override
    public void link(LinkContext ctx)
    {
        distance.resolve(ctx, "Distance");
        distance.validateRange(ctx, "Distance", 0.5f, 32.0f);
        gain.resolve(ctx, "Gain");
        maxSpeed.resolve(ctx, "MaxSpeed");
        holdHeight.resolve(ctx, "HoldHeight");
        sideOffset.resolve(ctx, "SideOffset");
        trail.resolve(ctx, "Trail");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.caster == null || !ctx.caster.isValid() || ctx.self == null || !ctx.self.isValid()) return;
        if (AbilityContext.sameEntity(ctx.caster, ctx.self)) return; // nothing to carry — self-grab is a no-op

        // NB: this runs inside RunnerTickSystem (an EntityTickingSystem), so ctx.commandBuffer
        // is a thread-local FORKED buffer — mutating another entity's live component through it
        // stages the write and races the physics tick (the jitter). Read + mutate transforms
        // via the shared ctx.store instead, exactly as ARCANE's GrabSystem does.
        TransformComponent grabberTransform = ctx.store.getComponent(ctx.caster, TransformComponent.getComponentType());
        HeadRotation grabberHead = ctx.store.getComponent(ctx.caster, HeadRotation.getComponentType());
        TransformComponent victimTransform = ctx.store.getComponent(ctx.self, TransformComponent.getComponentType());
        if (grabberTransform == null || grabberHead == null || victimTransform == null) return;

        Vector3d eye = new Vector3d(grabberTransform.getPosition());
        ModelComponent model = ctx.store.getComponent(ctx.caster, ModelComponent.getComponentType());
        if (model != null) eye.add(0.0, model.getModel().getEyeHeight(ctx.caster, ctx.commandBuffer), 0.0);

        Vector3d look = new Vector3d(grabberHead.getDirection());
        if (look.lengthSquared() < 1.0e-9) look.set(0.0, 0.0, 1.0);
        look.normalize();

        Vector3d hold = new Vector3d(eye).fma(ctx.scaled(distance), look);

        // Non-player victim (living NPC). Rather than out-muscle the MotionController (which owns
        // TransformComponent and fights any external move — every prior approach jittered), we do
        // what the builder entity tool does: FREEZE it. A Frozen NPC's whole role tick is skipped
        // (RoleSystems: no steering, no gravity, no MotionController write), so the entity is inert
        // and a plain setPosition holds it dead still. Full-3D hold point → looking up raises it.
        // The grip's OnEnd unfreezes (throw/release) so its physics resumes and a throw launches.
        boolean victimIsPlayer = ctx.store.getComponent(ctx.self, PlayerRef.getComponentType()) != null;
        if (!victimIsPlayer)
        {
            // Hold point at arm level (holdHeight above the grabber's feet) so it sits in the arms,
            // not up at eye height, while still following the aim up/down via look. TransformComponent
            // position is the entity's ORIGIN (feet), so drop by the model's vertical centre — else a
            // tall mob (bear) towers overhead instead of being centred on the hold point.
            Vector3d armAnchor = new Vector3d(grabberTransform.getPosition()).add(0.0, holdHeight.value(ctx), 0.0);
            Vector3d holdPos = new Vector3d(armAnchor).fma(ctx.scaled(distance), look);

            // Offset to the shoulder the entity was grabbed on (grip.side: -1 left / +1 right), so it
            // isn't dead-centre. Only when the grabber actually has a grip recorded; otherwise centred.
            GrippedEntity grip =
                ctx.store.getComponent(ctx.caster, GrippedEntity.getComponentType());
            float sideOffsetV = sideOffset.value(ctx);
            if (grip != null && sideOffsetV != 0.0f)
            {
                double h = Math.sqrt(look.x * look.x + look.z * look.z);
                if (h > 1.0e-6)
                    holdPos.add((look.z / h) * grip.side * sideOffsetV, 0.0, (-look.x / h) * grip.side * sideOffsetV);
            }

            double centreOffset = 0.5;
            BoundingBox box = ctx.store.getComponent(ctx.self, BoundingBox.getComponentType());
            if (box != null && box.getBoundingBox() != null)
            {
                var aabb = box.getBoundingBox();
                centreOffset = (aabb.getMin().y + aabb.getMax().y) * 0.5;
            }
            holdPos.y -= centreOffset;

            // Externally-stamped PIN SESSION (holder = the grabber): this channel re-anchors the
            // offset and refreshes the stamp each pulse; PinFollowSystem performs the actual
            // absolute transform write in the ordered PostMotion slot. Trail defaults to 0 — the
            // grab is RIGID at the shoulder. The channel ending (throw/release/interrupt) stops
            // the stamping and the session lapses; ReleaseGrip/ThrowEntity also clear it outright.
            Vector3d anchorOffset = new Vector3d(holdPos).sub(grabberTransform.getPosition());
            PullHold pin = ctx.store.getComponent(ctx.self, PullHold.getComponentType());
            if (pin == null || !pin.pinned)
            {
                PinOps.capture(ctx, ctx.self, ctx.caster,
                    anchorOffset, 0.0, 0.0, 0.0, 0.0, ctx.scaled(trail), 0.0, true, true);
            }
            else
            {
                pin.holder = ctx.caster;
                pin.pinX = anchorOffset.x;
                pin.pinY = anchorOffset.y;
                pin.pinZ = anchorOffset.z;
                pin.releaseTick = ctx.tick() + PinOps.RELEASE_GRACE_TICKS;
            }
            return;
        }

        // Player victim: ride the client-simulated knockback path (soft velocity spring).
        Vector3d victimPos = victimTransform.getPosition();
        Vector3d delta = new Vector3d(hold).sub(victimPos).mul(gain.value(ctx));

        double speed = delta.length();
        float maxSpeedV = maxSpeed.value(ctx);
        if (speed > maxSpeedV && speed > 1.0e-9) delta.mul(maxSpeedV / speed);

        Kinematics.knockback(ctx, ctx.self, new Vector3d(delta.x, delta.y, delta.z), ChangeVelocityType.Set);
    }
}
