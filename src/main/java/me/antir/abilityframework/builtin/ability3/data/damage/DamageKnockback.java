package me.antir.abilityframework.builtin.ability3.data.damage;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.ChangeVelocityType;
import com.hypixel.hytale.server.core.entity.knockback.KnockbackComponent;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.util.Kinematics;
import org.joml.Vector3d;

/**
 * The shove a damaging hit carries, authored INSIDE the hit rather than as a separate action
 * beside it — {@code DealDamage}'s {@code "Knockback"} block.
 *
 * <pre>{ "Type": "DealDamage", "Base": 4,
 *   "Knockback": { "Forward": 0.4, "Up": 0.08, "NpcScale": 7.5 } }</pre>
 *
 * <p><b>Why this is not just an ApplyVelocity next to the DealDamage.</b> A standalone velocity
 * action is invisible to the damage pipeline: nothing downstream of the hit can see it, so every
 * effect that wants to soften, cancel or reverse a hit's knockback has to be authored back into
 * the ability that dealt it. Written here, the impulse is published on the {@link Damage} event as
 * {@link Damage#KNOCKBACK_COMPONENT} — the same key native melee uses — so it reaches the engine's
 * own {@code ArmorKnockbackReduction} / {@code WieldingKnockbackReduction} and any content system
 * that wants a say, all of them contributing through {@link KnockbackComponent#addModifier} into
 * one order-independent product that {@code KnockbackSystems.ApplyKnockback} folds on the tick.
 *
 * <p>Because contributors MULTIPLY, the seam covers more than reduction: {@code 0} cancels the
 * shove outright and a NEGATIVE factor inverts it, turning an outward knock into a pull toward the
 * attacker — without the striking ability knowing such an effect exists.
 *
 * <p>Direction is the CASTER's aim (the attacker shoves along their swing), so a gathered arc of
 * targets is pushed as one, not radially away from each other. The impulse is written before the
 * damage dispatches, matching native melee: a system that cancels the damage should
 * {@code addModifier(0)} if it also means to cancel the shove.
 */
public final class DamageKnockback
{
    public enum Space
    {
        /** Forward follows the caster's yaw only — a level shove even while aiming down. */
        Horizontal,
        /** Forward follows the caster's full 3D aim, so an upward swing lifts. */
        Look;

        public static final EnumCodec<Space> CODEC = new EnumCodec<>(Space.class);
    }

    public enum Mode
    {
        Set,
        Add;

        public static final EnumCodec<Mode> CODEC = new EnumCodec<>(Mode.class);
    }

    public static final BuilderCodec<DamageKnockback> CODEC = BuilderCodec.builder(DamageKnockback.class, DamageKnockback::new)
        .append(new KeyedCodec<>("Forward", ScaledFloat.CODEC), (k, v) -> k.forward = v != null ? v : ScaledFloat.of(0.0f), k -> k.forward)
        .documentation("Impulse along the caster's aim. Negative pulls the target toward the caster.").add()
        .append(new KeyedCodec<>("Up", ScaledFloat.CODEC), (k, v) -> k.up = v != null ? v : ScaledFloat.of(0.0f), k -> k.up)
        .documentation("Upward impulse component.").add()
        .append(new KeyedCodec<>("Space", Space.CODEC), (k, v) -> k.space = v != null ? v : Space.Look, k -> k.space)
        .documentation("Forward basis: Look (full 3D aim, default) or Horizontal (yaw only).").add()
        .append(new KeyedCodec<>("Mode", Mode.CODEC), (k, v) -> k.mode = v != null ? v : Mode.Set, k -> k.mode)
        .documentation("Set (default) replaces the target's velocity; Add stacks onto it.").add()
        .append(new KeyedCodec<>("NpcScale", ScaledFloat.CODEC), (k, v) -> k.npcScale = v != null ? v : ScaledFloat.of(1.0f), k -> k.npcScale)
        .documentation("Multiplier applied for a NON-player target — authored values are player-sized and NPCs "
            + "need far more shove for the same felt knockback.").add()
        .append(new KeyedCodec<>("AirScale", ScaledFloat.CODEC), (k, v) -> k.airScale = v != null ? v : ScaledFloat.of(1.0f), k -> k.airScale)
        .documentation("Multiplier applied for an AIRBORNE target (default 1 = no air softening); uniform, so the "
            + "push direction is unchanged. Lower it to stop a combo juggling indefinitely.").add()
        .build();

    private ScaledFloat forward = ScaledFloat.of(0.0f);
    private ScaledFloat up = ScaledFloat.of(0.0f);
    private Space space = Space.Look;
    private Mode mode = Mode.Set;
    private ScaledFloat npcScale = ScaledFloat.of(1.0f);
    private ScaledFloat airScale = ScaledFloat.of(1.0f);

    public DamageKnockback() {}

    public void link(LinkContext ctx)
    {
        ctx.push("Knockback");
        try
        {
            forward.resolve(ctx, "Forward");
            up.resolve(ctx, "Up");
            npcScale.resolve(ctx, "NpcScale");
            airScale.resolve(ctx, "AirScale");
        }
        finally
        {
            ctx.pop();
        }
    }

    /**
     * Writes the impulse onto {@code target} and publishes it on {@code damage}. Call BEFORE the
     * damage dispatches so the pipeline's contributors can still reach it.
     */
    public void apply(AbilityContext ctx, Ref<EntityStore> target, Damage damage)
    {
        if (target == null || !target.isValid()) return;

        Ref<EntityStore> aimFrom = ctx.caster != null && ctx.caster.isValid() ? ctx.caster : target;
        HeadRotation head = ctx.store.getComponent(aimFrom, HeadRotation.getComponentType());
        if (head == null) return;

        Vector3d look = new Vector3d(head.getDirection());
        if (space != Space.Look) look.y = 0.0;
        if (look.lengthSquared() < 1.0e-6) look.set(0.0, 0.0, 1.0);
        look.normalize();

        float fwd = ctx.scaled(forward);
        float lift = ctx.scaled(up);
        float scale = ctx.scaled(npcScale);
        if (scale != 1.0f && ctx.store.getComponent(target, PlayerRef.getComponentType()) == null)
        {
            fwd *= scale;
            lift *= scale;
        }
        if (fwd == 0.0f && lift == 0.0f) return;

        Vector3d velocity = new Vector3d(look.x * fwd, look.y * fwd + lift, look.z * fwd);
        Kinematics.applyAirScale(ctx.store, target, velocity, ctx.scaled(airScale));

        ChangeVelocityType type = mode == Mode.Add ? ChangeVelocityType.Add : ChangeVelocityType.Set;
        KnockbackComponent knockback = Kinematics.knockbackComponent(ctx, target, velocity, type);
        damage.putMetaObject(Damage.KNOCKBACK_COMPONENT, knockback);
    }
}
