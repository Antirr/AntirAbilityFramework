package me.antir.abilityframework.builtin.titles.data.effect;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import me.antir.abilityframework.builtin.effectExtension.api.EntityEffects;

import javax.annotation.Nonnull;

public class EntityEffectEffect implements ITitleEffect
{
    @Nonnull
    public static final BuilderCodec<EntityEffectEffect> CODEC = BuilderCodec.builder(EntityEffectEffect.class, EntityEffectEffect::new)
            .append(new KeyedCodec<>("EffectId", Codec.STRING),
                    (effect, value) -> effect.effectId = value != null ? value : "", effect -> effect.effectId).add()
            .build();

    private String effectId = "";

    @Override
    public String getUiColor() { return "#6880d0"; }

    @Override
    public String getDescription()
    {
        return "Applies " + effectId;
    }

    public static EntityEffectEffect create(@Nonnull String effectId)
    {
        EntityEffectEffect effect = new EntityEffectEffect();
        effect.effectId = effectId;
        return effect;
    }

    @Override
    public void apply(TitleEffectContext ctx)
    {
        int effectIndex = EntityEffect.getAssetMap().getIndexOrDefault(effectId, Integer.MIN_VALUE);
        if (effectIndex == Integer.MIN_VALUE) return;

        EntityEffect effect = EntityEffect.getAssetMap().getAsset(effectId);
        if (effect == null) return;

        EntityEffects.applyInfinite(ctx.ref, ctx.commandBuffer, effectIndex, effect);
    }

    @Override
    public void remove(TitleEffectContext ctx)
    {
        int effectIndex = EntityEffect.getAssetMap().getIndexOrDefault(effectId, Integer.MIN_VALUE);
        if (effectIndex == Integer.MIN_VALUE) return;

        EntityEffects.remove(ctx.ref, ctx.commandBuffer, effectIndex);
    }
}
