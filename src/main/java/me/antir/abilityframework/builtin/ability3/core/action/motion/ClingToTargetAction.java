package me.antir.abilityframework.builtin.ability3.core.action.motion;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.protocol.ChangeVelocityType;
import com.hypixel.hytale.server.core.entity.knockback.KnockbackComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import org.joml.Vector3d;

/**
 * The "grab-onto" carry — the mirror image of {@link HoldInFrontAction}. Where the normal grab freezes the
 * victim and hauls it in front of the grabber, this leaves the victim free and drags the GRABBER to it each
 * tick: the caster clings on and is pulled toward an attach point a fixed {@code Distance} from the victim
 * (on whatever bearing the caster currently has, so it stays where it grabbed on) at {@code Height} above the
 * victim's feet. As the victim runs around, the grabber is towed along and won't let go.
 *
 * <p>Runs in the {@code OnTick} of a victim-side channel (caster = grabber, self = victim). The grabber is
 * usually a player, so it rides the same client-simulated knockback spring the player-victim branch of
 * {@link HoldInFrontAction} uses; a non-player grabber is best-effort {@code setPosition}.
 *
 * <pre>{ "Type": "Cling", "Distance": 1.4, "Height": 0.6, "Gain": 0.5, "MaxSpeed": 6.0 }</pre>
 */
public class ClingToTargetAction implements Action
{
    public static final BuilderCodec<ClingToTargetAction> CODEC = BuilderCodec.builder(ClingToTargetAction.class, ClingToTargetAction::new)
        .append(new KeyedCodec<>("Distance", ScaledFloat.CODEC), (a, v) -> a.distance = v, a -> a.distance)
        .documentation("Blocks to hold from the victim, on the caster's current bearing (default 1.4).").add()
        .append(new KeyedCodec<>("Height", ScaledFloat.CODEC), (a, v) -> a.height = v, a -> a.height)
        .documentation("Blocks above the victim's feet to cling at (default 0.6).").add()
        .append(new KeyedCodec<>("Gain", ScaledFloat.CODEC), (a, v) -> a.gain = v, a -> a.gain)
        .documentation("Fraction of the remaining offset applied as velocity each tick (spring stiffness; default 0.5).").add()
        .append(new KeyedCodec<>("MaxSpeed", ScaledFloat.CODEC), (a, v) -> a.maxSpeed = v, a -> a.maxSpeed)
        .documentation("Player grabber: velocity magnitude cap for the knockback spring, blocks/s (default 6).").add()
        .build();

    private ScaledFloat distance = ScaledFloat.of(1.4f);
    private ScaledFloat height = ScaledFloat.of(0.6f);
    private ScaledFloat gain = ScaledFloat.of(0.5f);
    private ScaledFloat maxSpeed = ScaledFloat.of(6.0f);

    public ClingToTargetAction() {}

    public ClingToTargetAction distance(float distance) { this.distance = ScaledFloat.of(distance); return this; }
    public ClingToTargetAction height(float height) { this.height = ScaledFloat.of(height); return this; }
    public ClingToTargetAction gain(float gain) { this.gain = ScaledFloat.of(gain); return this; }
    public ClingToTargetAction maxSpeed(float maxSpeed) { this.maxSpeed = ScaledFloat.of(maxSpeed); return this; }

    @Override
    public void link(LinkContext ctx)
    {
        distance.resolve(ctx, "Distance");
        height.resolve(ctx, "Height");
        gain.resolve(ctx, "Gain");
        maxSpeed.resolve(ctx, "MaxSpeed");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.caster == null || !ctx.caster.isValid() || ctx.self == null || !ctx.self.isValid()) return;
        if (AbilityContext.sameEntity(ctx.caster, ctx.self)) return;

        // Read + mutate via the shared store — this runs inside RunnerTickSystem's forked buffer.
        TransformComponent grabberTransform = ctx.store.getComponent(ctx.caster, TransformComponent.getComponentType());
        TransformComponent victimTransform = ctx.store.getComponent(ctx.self, TransformComponent.getComponentType());
        if (grabberTransform == null || victimTransform == null) return;

        Vector3d victimPos = victimTransform.getPosition();
        Vector3d grabberPos = grabberTransform.getPosition();

        // Attach point: hold at Distance from the victim on the caster's current horizontal bearing, so the
        // grabber stays on the side it grabbed from and is towed as the victim moves.
        Vector3d bearing = new Vector3d(grabberPos.x - victimPos.x, 0.0, grabberPos.z - victimPos.z);
        if (bearing.lengthSquared() < 1.0e-6) bearing.set(0.0, 0.0, 1.0);
        bearing.normalize().mul(distance.value(ctx));
        Vector3d attach = new Vector3d(victimPos.x + bearing.x, victimPos.y + height.value(ctx), victimPos.z + bearing.z);

        boolean grabberIsPlayer = ctx.store.getComponent(ctx.caster, PlayerRef.getComponentType()) != null;
        if (!grabberIsPlayer)
        {
            grabberTransform.setPosition(attach);
            return;
        }

        // Player grabber: ride the client-simulated knockback spring toward the attach point.
        Vector3d delta = new Vector3d(attach).sub(grabberPos).mul(gain.value(ctx));
        double speed = delta.length();
        float maxSpeedV = maxSpeed.value(ctx);
        if (speed > maxSpeedV && speed > 1.0e-9) delta.mul(maxSpeedV / speed);

        KnockbackComponent knockback = ctx.ensureComponent(ctx.caster, KnockbackComponent.getComponentType());
        knockback.setVelocity(new Vector3d(delta.x, delta.y, delta.z));
        knockback.setVelocityType(ChangeVelocityType.Set);
        knockback.setDuration(0.0f);
        knockback.setTimer(0.0f);
    }
}
