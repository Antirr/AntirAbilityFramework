package me.antir.abilityframework.builtin.ability3.core.action.guard;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import com.hypixel.hytale.server.core.entity.effect.EffectControllerComponent;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.data.FailReason;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Passes while the caster carries an entity effect — the engine-effect counterpart of the
 * Data/Stat gates: {"Type": "HasEffect", "Effect": "arcane_endless_field_stun"}. Wrap in Not
 * to gate on its absence. Reach for this (over a bare DataStore flag) when the "is X active"
 * state is a genuine status effect with its own duration, VFX or movement/ability disables;
 * the effect's own expiry then clears the gate for free.
 */
public class HasEffectGuard implements Action
{
    public static final BuilderCodec<HasEffectGuard> CODEC = BuilderCodec.builder(HasEffectGuard.class, HasEffectGuard::new)
        .append(new KeyedCodec<>("Effect", com.hypixel.hytale.codec.Codec.STRING, true), (c, v) -> c.effectId = v, c -> c.effectId).add()
        .build();

    // The authored id (JSON or code); interned to the index in link.
    private String effectId;
    private int effect = Integer.MIN_VALUE;

    public String effectId() {
        return effectId;
    }

    /** The interned effect asset index, or {@code Integer.MIN_VALUE} before link / on an unknown id. */
    public int effect() {
        return effect;
    }

    @Override
    public boolean sideEffectFree() {
        return true;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (effectId == null) ctx.error("HasEffect is missing its \"Effect\"");
        else effect = ctx.assetIndex(EntityEffect.getAssetMap(), "entity effect", "Effect", effectId);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (effect == Integer.MIN_VALUE)
        {
            ctx.fail(FailReason.GUARD, "HasEffect");
            return;
        }
        EffectControllerComponent controller = ctx.commandBuffer.getComponent(ctx.caster, EffectControllerComponent.getComponentType());
        if (controller == null || !controller.hasEffect(effect))
            ctx.fail(FailReason.GUARD, "HasEffect");
    }
}
