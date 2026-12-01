package me.antir.abilityframework.builtin.ability.data.actions.effect;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.ChangeVelocityType;
import com.hypixel.hytale.server.core.entity.knockback.KnockbackComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.components.PendingAttach;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.sources.Aim;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.constructEntity.Placement;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.joml.Vector3d;

import javax.annotation.Nullable;

/**
 * Shoves something away from the caster.
 *
 * <pre>
 * { "Knockback": { "Strength": 8, "Vertical": 3 } }
 * { "Knockback": { "Strength": -6 } }
 * { "Knockback": { "Strength": 0.4, "Vertical": 18, "NpcScale": 7.5 } }
 * { "Knockback": { "Strength": 2.2, "Space": "Look" } }
 * </pre>
 *
 * <ul>
 * <li>{@code "Strength"}: horizontal shove; negative pulls. The direction is normalised, so distance
 *     does not scale it (write falloff into the formula).</li>
 * <li>{@code "Vertical"}: added straight up, in engine velocity units (gravity 32 blocks/s^2, so
 *     {@code v} rises {@code v^2/64} blocks: 14 is a three-block pop, 38 a launch).</li>
 * <li>{@code "Space"}: {@code Away} (default) shoves along each target's own line from the caster;
 *     {@code Look} uses the caster's levelled aim so a sweep throws everything one way (falls back
 *     to {@code Away} with no aim). Height is always {@code Vertical}'s alone.</li>
 * <li>{@code "NpcScale"}: horizontal multiplier for non-player targets.</li>
 * </ul>
 *
 * <p>Writes the knockback lease so resistance systems apply. Horizontal and vertical are not on one
 * scale: {@code HackKnockbackValues} multiplies config-less X/Z by 25, and for NPCs
 * {@code MotionControllerBase.addVelocity} then damps horizontal by
 * {@code 0.18 * velocityResistance} (about 0.044), roughly cancelling. So write {@code Strength} at
 * about a 25th of the equivalent {@code Vertical}, and use {@code NpcScale} to close the NPC gap.
 */
public final class Knockback implements IAction
{
    private static final double MIN_LENGTH_SQ = 1.0e-8;

    private final Value strength;
    @Nullable
    private final Value vertical;
    @Nullable
    private final Value npcScale;
    private final boolean alongLook;
    private final Subject subject;

    public Knockback(Value strength, @Nullable Value vertical, @Nullable Value npcScale, boolean alongLook, Subject subject)
    {
        this.strength = strength;
        this.vertical = vertical;
        this.npcScale = npcScale;
        this.alongLook = alongLook;
        this.subject = subject;
    }

    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        if (!Bson.has(config, "Strength"))
        {
            out.error("Strength", "a knockback needs a strength to shove with");
            return;
        }

        String space = Bson.str(config, "Space", "Away");
        boolean alongLook = "Look".equalsIgnoreCase(space);
        if (!alongLook && !"Away".equalsIgnoreCase(space))
        {
            out.error("Space", Bson.badWord(space, "space", "Away", "Look"));
            return;
        }

        out.emit(new Knockback(
            out.value(Bson.get(config, "Strength"), "Knockback.Strength", 0.0f),
            Bson.has(config, "Vertical")
                ? out.value(Bson.get(config, "Vertical"), "Knockback.Vertical", 0.0f) : null,
            Bson.has(config, "NpcScale")
                ? out.value(Bson.get(config, "NpcScale"), "Knockback.NpcScale", 1.0f) : null,
            alongLook,
            Subject.of(config, "Target", out, Subject.Target)));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null) return;

        float push = this.strength.get(ctx);
        float lift = this.vertical == null ? 0.0f : this.vertical.get(ctx);

        // Horizontal only: the engine damps an NPC's horizontal and leaves its vertical alone.
        if (this.npcScale != null && push != 0.0f
            && ctx.getComponent(target, PlayerRef.getComponentType()) == null)
        {
            push *= this.npcScale.get(ctx);
        }
        if (push == 0.0f && lift == 0.0f) return;

        Vector3d shove = direction(ctx, target);
        if (shove == null) return;

        // On top of the caster there is no "away"; lift still applies.
        if (shove.lengthSquared() < MIN_LENGTH_SQ) shove.set(0.0, 0.0, 0.0);
        else shove.normalize().mul(push);

        shove.y += lift;

        // Add, so a shove during a fall does not cancel the fall.
        lease(ctx, target, shove, ChangeVelocityType.Add);
    }

    /**
     * Writes a one-shot knockback lease and reports work; null when it cannot attach. Shared with
     * Explosion and ApplyVelocity's fallback.
     */
    @Nullable
    public static KnockbackComponent lease(AbilityContext ctx, Ref<EntityStore> target, Vector3d velocity,
                                           ChangeVelocityType type)
    {
        KnockbackComponent knockback = PendingAttach.attach(ctx.getStore(), target,
            KnockbackComponent.getComponentType(), KnockbackComponent::new, ctx.tick());
        if (knockback == null) return null;

        knockback.setVelocity(velocity);
        knockback.setVelocityType(type);
        knockback.setDuration(0.0f);
        knockback.setTimer(0.0f);
        ctx.worked = true;
        return knockback;
    }

    /** Levelled and unnormalised; always a fresh vector, since the caller scales it in place. */
    @Nullable
    private Vector3d direction(AbilityContext ctx, Ref<EntityStore> target)
    {
        if (this.alongLook)
        {
            // No head rotation, or looking straight up: fall through to the geometric shove.
            Vector3d look = Placement.level(Aim.direction(ctx));
            if (look != null) return look;
        }

        TransformComponent from = ctx.getStore().getComponent(ctx.getCasterRef(), TransformComponent.getComponentType());
        TransformComponent to = ctx.getStore().getComponent(target, TransformComponent.getComponentType());
        if (from == null || to == null) return null;

        Vector3d away = new Vector3d(to.getPosition()).sub(from.getPosition());
        away.y = 0.0;
        return away;
    }
}
