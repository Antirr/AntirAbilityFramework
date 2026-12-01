package me.antir.abilityframework.builtin.ability3.core.action.motion;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Falloff;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.ChangeVelocityType;
import com.hypixel.hytale.server.core.entity.Frozen;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.physics.component.Velocity;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import me.antir.abilityframework.builtin.ability3.component.Marker.PullHold;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ProjectileBehavior;
import me.antir.abilityframework.builtin.ability3.core.query.EntityReach;
import me.antir.abilityframework.builtin.ability3.core.query.EntityScan;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.util.Kinematics;
import org.joml.Vector3d;

/**
 * Radial pull/push around ctx.self with a per-entity stat immunity — Pull Orb's
 * gravitation: everything is pulled by default (including the owner), and any entity
 * carrying the immunity AbilityData flag is exempt:
 * <pre>{"Type": "Pull", "Radius": 6.0, "Strength": 0.8,
 *  "ImmunityData": "BlueAttuned", "IncludeOwner": true}</pre>
 *
 * <p>{@code ResistData} is the GRADED sibling of {@code ImmunityData}: a 0..1 number read off each
 * target that attenuates the grip on them alone — force, lift, reel cap and effective radius all
 * scale by {@code 1 - resist}, so a partly resistant entity is pulled more slowly and only from
 * closer in, rather than flipping between untouched and fully caught.
 *
 * <p>Two grip models, selected by {@code Hold}:
 * <ul>
 *   <li><b>Impulse (default, {@code Hold:false})</b> — each pulse <em>adds</em> a velocity toward
 *   (Pull) or away from (Push) the center, magnitude {@code Strength} scaled by {@code Falloff}.
 *   This is a shove/blast: momentum accumulates, so it flings rather than holds. {@code Vertical}
 *   adds a separate upward pop. Used by the red push-orbs.</li>
 *   <li><b>Hold ({@code Hold:true}) — a "gravity well" tractor.</b> Each pulse <em>sets</em> the
 *   target's velocity to {@code (center - pos) * stiffness}. Because the velocity is proportional
 *   to the remaining offset it decays to zero at the center — the entity glides in and <b>settles</b>
 *   with no overshoot (the fling-and-orbit of the impulse model is gone). Stiffness ramps from
 *   {@code OuterGain} at the rim up to {@code Strength} at the center (shaped by {@code Falloff}),
 *   so it grips hardest — feels locked — at the center and is a gentle, escapable tug at the rim.
 *   The target is re-read as the orb's live position every tick, so a gliding orb drags its captives
 *   along and anything entering the radius is caught the same tick. Setting velocity also overrides
 *   gravity while held; {@code Vertical} (0..1) scales how much of the vertical offset is applied
 *   (how far captives are lifted to the orb). Mirrors the player carry in {@code HoldInFrontAction}.</li>
 * </ul>
 */
public class PullAction implements Action
{
    public enum Mode
    {
        Pull,
        Push;

        public static final EnumCodec<Mode> CODEC = new EnumCodec<>(Mode.class);
    }

    public static final BuilderCodec<PullAction> CODEC = BuilderCodec.builder(PullAction.class, PullAction::new)
        .append(new KeyedCodec<>("Radius", ScaledFloat.CODEC, true), (a, v) -> a.radius = v, a -> a.radius).add()
        .append(new KeyedCodec<>("Strength", ScaledFloat.CODEC), (a, v) -> a.strength = v, a -> a.strength)
        .documentation("Impulse: velocity added per pulse. Hold: spring stiffness at the CENTER (hardest grip).").add()
        .append(new KeyedCodec<>("Vertical", ScaledFloat.CODEC), (a, v) -> a.vertical = v, a -> a.vertical)
        .documentation("Impulse: separate upward pop added. Hold: multiplier (0..1) on the vertical offset (how far captives lift to the orb).").add()
        .append(new KeyedCodec<>("Mode", Mode.CODEC), (a, v) -> a.mode = v, a -> a.mode).add()
        .append(new KeyedCodec<>("Falloff", Falloff.CODEC), (a, v) -> a.falloff = v, a -> a.falloff)
        .documentation("Impulse: scales the added velocity by distance. Hold: shapes the OuterGain->Strength stiffness ramp.").add()
        .append(new KeyedCodec<>("Hold", Codec.BOOLEAN), (a, v) -> a.hold = v, a -> a.hold)
        .documentation("true = settling-spring gravity well (holds at center, rides the orb); false (default) = additive impulse shove.").add()
        .append(new KeyedCodec<>("OuterGain", ScaledFloat.CODEC), (a, v) -> a.outerGain = v, a -> a.outerGain)
        .documentation("Hold only: spring stiffness at the RIM (the gentle, escapable tug). Stiffness ramps OuterGain -> Strength toward the center.").add()
        .append(new KeyedCodec<>("MaxSpeed", ScaledFloat.CODEC), (a, v) -> a.maxSpeed = v, a -> a.maxSpeed)
        .documentation("Hold only: cap (blocks/s) on the reel-in velocity so a distant catch is not a teleport.").add()
        .append(new KeyedCodec<>("Trail", ScaledFloat.CODEC), (a, v) -> a.trail = v, a -> a.trail)
        .documentation("Hold NPCs only: exponential trailing rate of the pin session (captives glide a beat behind the well; 0 = rigid snap; default 8).").add()
        .append(new KeyedCodec<>("HoldRadius", ScaledFloat.CODEC), (a, v) -> a.holdRadius = v, a -> a.holdRadius)
        .documentation("Hold NPCs only: offset length the reel settles at around the center (default 0.5).").add()
        .append(new KeyedCodec<>("Vary", ScaledFloat.CODEC), (a, v) -> a.vary = v, a -> a.vary)
        .documentation("Hold NPCs only: 0..1 per-captive random variance on reel and trail so a crowd moves organically (default 0.3).").add()
        .append(new KeyedCodec<>("ResetAnimation", Codec.BOOLEAN), (a, v) -> a.resetAnimation = v != null && v, a -> a.resetAnimation)
        .documentation("Hold NPCs only: reset the captive's Movement animation to Idle while held (default false — victims keep flailing).").add()
        .append(new KeyedCodec<>("LaunchedHoldSeconds", ScaledFloat.CODEC), (a, v) -> a.launchedHoldSeconds = v, a -> a.launchedHoldSeconds)
        .documentation("Hold NPCs only: while the well is LAUNCHED (flying as a projectile), new captures are only dragged this long before being released with immunity — a fly-by tugs, it doesn't collect. 0 (default) = launched captures hold like normal. Pre-launch captives are never affected.").add()
        .append(new KeyedCodec<>("ImmunityData", Codec.STRING), (a, v) -> a.immunityData = v != null ? v : "", a -> a.immunityData)
        .documentation("Entities with this AbilityData flag >= 1 are not moved.").add()
        .append(new KeyedCodec<>("ResistData", Codec.STRING), (a, v) -> a.resistData = v != null ? v : "", a -> a.resistData)
        .documentation("AbilityData NUMBER key on the TARGET, 0..1, grading how much this well's grip is attenuated for "
                + "them: 0 (or absent) = full force, 1 = untouched. Scales Strength, OuterGain, Vertical and MaxSpeed, and "
                + "shrinks the effective Radius for that entity alone (the well's reach does not shrink for anyone else). "
                + "The graded sibling of ImmunityData — a partly resistant entity is pulled slower AND only from closer, "
                + "instead of being all-or-nothing.").add()
        .append(new KeyedCodec<>("IncludeOwner", Codec.BOOLEAN), (a, v) -> a.includeOwner = v, a -> a.includeOwner).add()
        .append(new KeyedCodec<>("Scope", EntityScan.Scope.CODEC), (a, v) -> a.scope = v, a -> a.scope)
        .documentation("Spatial set to affect: Tangible (players+mobs, default), Items, or All.").add()
        .build();

    private ScaledFloat radius = ScaledFloat.of(5.0f);
    private ScaledFloat strength = ScaledFloat.of(0.6f);
    private ScaledFloat vertical = ScaledFloat.of(0.0f);
    private Mode mode = Mode.Pull;
    private Falloff falloff = Falloff.Linear;
    private boolean hold = false;
    private ScaledFloat outerGain = ScaledFloat.of(0.5f);
    private ScaledFloat maxSpeed = ScaledFloat.of(24.0f);
    private ScaledFloat trail = ScaledFloat.of(8.0f);
    private ScaledFloat holdRadius = ScaledFloat.of(0.5f);
    private ScaledFloat vary = ScaledFloat.of(0.3f);
    private boolean resetAnimation;
    private ScaledFloat launchedHoldSeconds = ScaledFloat.of(0.0f);
    private String immunityData = "";
    private int immunityDataIndex = -1;
    private String resistData = "";
    private int resistDataIndex = -1;
    private boolean includeOwner = true;
    private EntityScan.Scope scope = EntityScan.Scope.Tangible;

    /** Integration step for the NPC setPosition reel; matches the orb's every-tick OnTick (0.05s). */
    private static final double HOLD_TICK_SECONDS = 0.05;
    /**
     * Ticks a frozen NPC stays held after the well last touched it before PullHoldSystem releases it.
     * A small grace so a one-tick gather miss doesn't flicker the freeze; the well re-stamps it each tick.
     */
    private static final int HOLD_RELEASE_GRACE_TICKS = 4;

    @Override
    public void link(LinkContext ctx)
    {
        radius.resolve(ctx, "Radius");
        radius.validateRange(ctx, "Radius", 0.1f, 64.0f);
        strength.resolve(ctx, "Strength");
        vertical.resolve(ctx, "Vertical");
        outerGain.resolve(ctx, "OuterGain");
        maxSpeed.resolve(ctx, "MaxSpeed");
        trail.resolve(ctx, "Trail");
        holdRadius.resolve(ctx, "HoldRadius");
        vary.resolve(ctx, "Vary");
        vary.validateRange(ctx, "Vary", 0.0f, 1.0f);
        launchedHoldSeconds.resolve(ctx, "LaunchedHoldSeconds");
        launchedHoldSeconds.validateRange(ctx, "LaunchedHoldSeconds", 0.0f, 30.0f);
        if (!immunityData.isEmpty()) immunityDataIndex = DataKeys.intern(immunityData);
        if (!resistData.isEmpty()) resistDataIndex = DataKeys.intern(resistData);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        TransformComponent transform = ctx.commandBuffer.getComponent(ctx.self, TransformComponent.getComponentType());
        if (transform == null) return;
        Vector3d center = new Vector3d(transform.getPosition());
        double range = ctx.scaled(radius);
        float force = ctx.scaled(strength);
        float up = ctx.scaled(vertical);
        float rimK = ctx.scaled(outerGain);
        float cap = ctx.scaled(maxSpeed);
        double sign = mode == Mode.Pull ? -1.0 : 1.0;

        EntityScan.nearby(ctx.commandBuffer, center, range, scope,
            target -> applyTo(ctx, center, range, force, up, rimK, cap, sign, target),
            target -> !AbilityContext.sameEntity(target, ctx.self)
                && (includeOwner || !AbilityContext.sameEntity(target, ctx.caster))
                && EntityReach.allows(ctx, target));
    }

    private void applyTo(AbilityContext ctx, Vector3d center, double range, float force, float up,
                         float rimK, float cap, double sign, Ref<EntityStore> target)
    {
        if (!immunityData.isEmpty() && AbilityData.isActive(ctx.commandBuffer, target, immunityDataIndex))
        {
            // Gaining the immunity mid-hold releases an NPC this well pinned (players just stop
            // receiving velocity) — attuning while captured frees you, like the stateless spring did.
            PullHold held = ctx.store != null ? ctx.store.getComponent(target, PullHold.getComponentType()) : null;
            if (held != null && held.pinned && AbilityContext.sameEntity(held.holder, ctx.self))
                PinOps.release(ctx, target, held, PinOps.RELEASE_GRACE_TICKS);
            return;
        }

        // Graded resistance: 0 (or no key) leaves every number exactly as authored, so a target that
        // never heard of this well behaves as it always did. 1 is full exemption, same outcome as
        // ImmunityData above — but without the pin release, since a resistance that ramps to 1 while
        // an NPC is already pinned only takes effect on the NEXT capture (PinOps snapshots the reel
        // speeds into the session; re-reading them mid-pin is deliberately not done here).
        float grip = 1.0f;
        if (resistDataIndex >= 0)
        {
            double resist = AbilityData.read(ctx.commandBuffer, target, resistDataIndex, 0.0);
            if (resist > 0.0)
            {
                grip = (float) Math.max(0.0, 1.0 - Math.min(1.0, resist));
                if (grip <= 0.0f) return;
            }
        }

        TransformComponent targetTransform = ctx.commandBuffer.getComponent(target, TransformComponent.getComponentType());
        if (targetTransform == null) return;
        Vector3d position = targetTransform.getPosition();
        double dx = position.x - center.x;
        double dy = position.y - center.y;
        double dz = position.z - center.z;
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        // Per-target reach: the well's authored radius is unchanged for everyone else — only this
        // entity is caught from closer in. Falloff still shapes against the TRUE range, so the cut-off
        // lands where the force was already near zero rather than clipping a strong pull.
        if (distance > range * grip) return;

        if (grip < 1.0f)
        {
            force *= grip;
            up *= grip;
            rimK *= grip;
            cap *= grip;
        }

        if (hold)
        {
            applyHold(ctx, center, range, force, up, rimK, cap, sign, target, position, distance);
            return;
        }

        double scale = falloff.scale(distance, range);
        if (scale <= 0.0) return;
        double nx;
        double nz;
        if (distance < 1.0e-6)
        {
            nx = 0.0;
            nz = 1.0;
        }
        else
        {
            nx = dx / distance;
            nz = dz / distance;
        }
        Kinematics.knockback(ctx, target,
            new Vector3d(nx * force * scale * sign, up * scale, nz * force * scale * sign), ChangeVelocityType.Add);
    }

    /**
     * Settling-spring tractor (the gravity well). The velocity IS the offset toward the center scaled
     * by a stiffness that ramps rimK -> Strength inward, so it shrinks to zero at the center (settles,
     * no overshoot) yet grips hardest there. {@code Set} overwrites momentum + gravity each tick, so
     * captives hold and ride the orb. {@code sign} is -1 for Pull (toward center), +1 for Push.
     */
    private void applyHold(AbilityContext ctx, Vector3d center, double range, float centerK, float up,
                           float rimK, float cap, double sign, Ref<EntityStore> target,
                           Vector3d position, double distance)
    {
        // Offset toward the center (Pull) — the spring pulls the entity down this vector.
        double ox = (center.x - position.x) * -sign;
        double oy = (center.y - position.y) * -sign;
        double oz = (center.z - position.z) * -sign;

        // Grip ramps rimK (rim) -> centerK (center); the falloff shape is 1 at the center, 0 at the rim.
        double stiffness = rimK + (centerK - rimK) * falloff.scale(distance, range);
        if (stiffness <= 0.0) return;

        // Desired inward velocity (blocks/s): toward the center, shrinking to zero at the center so the
        // entity settles without overshoot, capped so a rim catch is a strong pull and not a teleport.
        double vx = ox * stiffness;
        double vy = oy * stiffness * up;
        double vz = oz * stiffness;
        double speed = Math.sqrt(vx * vx + vy * vy + vz * vz);
        if (cap > 0.0f && speed > cap && speed > 1.0e-9)
        {
            double s = cap / speed;
            vx *= s;
            vy *= s;
            vz *= s;
        }

        if (ctx.store == null) return;

        // The move channel MUST split by entity kind — the two are simulated on opposite sides of the wire:
        //
        //  - A PLAYER is client-simulated; the server can't setPosition it (rubber-bands), but a physics
        //    Velocity `Set` is consumed by GenericVelocityInstructionSystem as a direct velocity.set the
        //    client integrates + interpolates → smooth. This is the channel that already reeled players well.
        //
        //  - A LIVING NPC's MotionController both SCALES velocity (horizontal ×~0.18, vertical ×1 — verified
        //    in MotionControllerBase.addVelocity) AND rewrites its own position every tick, so NO velocity
        //    channel can send it straight at the center (that is the "vertical great, horizontal dead" and
        //    the setPosition-jitter we kept hitting). So we FREEZE it and drive the transform directly —
        //    for Pull as a sticky PIN SESSION (captured once here, then PinFollowSystem reels/trails it
        //    until the well despawns or an Unpin/immunity releases it), for Push as the legacy per-pulse
        //    outward step stamped alive each pulse.
        if (ctx.store.getComponent(target, PlayerRef.getComponentType()) != null)
        {
            Velocity velocity = ctx.store.getComponent(target, Velocity.getComponentType());
            if (velocity != null)
            {
                velocity.addInstruction(new Vector3d(vx, vy, vz), null, ChangeVelocityType.Set);
                return;
            }
            // Rare: a player with no physics Velocity component — best-effort knockback.
            Kinematics.knockback(ctx, target, new Vector3d(vx, vy, vz), ChangeVelocityType.Set);
            return;
        }

        TransformComponent tf = ctx.store.getComponent(target, TransformComponent.getComponentType());
        if (tf == null) return;

        // NPC + Pull: a sticky PIN SESSION (PinFollowSystem drives it — reel toward the center with
        // per-captive trailing/variance) instead of the old stateless per-pulse integration. OuterGain
        // maps to the reel speed at the rim and Strength to the speed at the center (capped by
        // MaxSpeed); Falloff/Vertical only shape the player spring now. Already-marked entities are
        // in a session (this or another holder) or an Unpin immunity window — leave them be.
        if (sign < 0.0)
        {
            if (ctx.store.getComponent(target, PullHold.getComponentType()) != null) return;
            Vector3d offset = new Vector3d(position.x - center.x, position.y - center.y, position.z - center.z);
            double capped = cap > 0.0f ? cap : Double.MAX_VALUE;
            double reelSpeedV = Math.min(rimK, capped);
            double reelRampV = Math.max(0.0, Math.min(centerK, capped) - reelSpeedV);
            PullHold session = PinOps.capture(ctx, target, ctx.self, offset, distance, reelSpeedV, reelRampV,
                ctx.scaled(holdRadius), ctx.scaled(trail), ctx.scaled(vary), !resetAnimation, false);

            // Mid-flight sweep: while the well is LAUNCHED, new captures are transient — dragged
            // for LaunchedHoldSeconds then released with immunity. Captives grabbed BEFORE the
            // launch already hold sessions (skipped above) and stay connected the whole flight.
            float launchedHold = ctx.scaled(launchedHoldSeconds);
            if (launchedHold > 0.0f
                && ctx.commandBuffer.getComponent(ctx.self, ProjectileBehavior.componentType()) != null)
                session.expireTick = ctx.tick() + ctx.secondsToTicks(launchedHold);
            return;
        }

        // NPC + Push keeps the legacy per-pulse outward drive (a pin session only reels inward).
        ctx.ensureComponent(target, Frozen.getComponentType());
        PullHold hold = ctx.ensureComponent(target, PullHold.getComponentType());
        hold.releaseTick = ctx.tick() + HOLD_RELEASE_GRACE_TICKS;
        Vector3d p = tf.getPosition();
        tf.setPosition(new Vector3d(
            p.x + vx * HOLD_TICK_SECONDS,
            p.y + vy * HOLD_TICK_SECONDS,
            p.z + vz * HOLD_TICK_SECONDS));
    }
}
