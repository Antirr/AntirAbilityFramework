package me.antir.abilityframework.builtin.attributes.data.titles;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import me.antir.abilityframework.builtin.attributes.api.AttributeService;
import me.antir.abilityframework.builtin.attributes.data.AttributeModifier;
import me.antir.abilityframework.builtin.titles.data.effect.ITitleEffect;
import me.antir.abilityframework.builtin.titles.data.effect.TitleEffectContext;

import javax.annotation.Nonnull;

/**
 * Applies an attribute modifier when a title is granted and removes it when the title is removed.
 *
 * <p>JSON example:
 * <pre>{@code {"Type": "Attribute", "Attribute": "vitality", "CalculationType": "ADDITIVE", "Amount": 5.0}}</pre>
 */
public class AttributeModifierEffect implements ITitleEffect
{
    public static final BuilderCodec<AttributeModifierEffect> CODEC;

    private String attributeId = "";
    private float amount = 0f;
    private AttributeModifier.ModifierOp calculationType     = AttributeModifier.ModifierOp.ADDITIVE;
    private AttributeModifier.ModifierTarget target = AttributeModifier.ModifierTarget.VALUE;
    private AttributeModifier.ApplicationType applicationType = AttributeModifier.ApplicationType.PERSISTENT;

    @Override
    public void apply(@Nonnull TitleEffectContext ctx)
    {
        // KEEP: a title's modifier lasts as long as the title is held, and only grant/remove
        // dispatches it — a death wipe would drop it silently.
        AttributeService.putModifier(ctx.ref, ctx.commandBuffer, attributeId, modifierKey(ctx),
                new AttributeModifier(amount, calculationType, target, applicationType, AttributeModifier.PersistenceType.KEEP));
    }

    @Override
    public void remove(@Nonnull TitleEffectContext ctx)
    {
        AttributeService.removeModifier(ctx.ref, ctx.commandBuffer, attributeId, modifierKey(ctx));
    }

    @Override
    public String getDescription()
    {
        if (calculationType == AttributeModifier.ModifierOp.MULTIPLICATIVE)
        {
            return ("×" + (1f + amount)) + " " + attributeId;
        }
        String sign = amount >= 0 ? "+" : "";
        return sign + amount + " " + attributeId;
    }

    @Override
    public String getUiColor() { return amount >= 0 ? "#5ab08e" : "#c85050"; }

    private String modifierKey(@Nonnull TitleEffectContext ctx)
    {
        return "title:" + ctx.title.getId() + ":attr:" + attributeId;
    }

    static
    {
        CODEC = BuilderCodec.builder(AttributeModifierEffect.class, AttributeModifierEffect::new)
                .append(new KeyedCodec<>("Attribute", Codec.STRING), (effect, value) -> effect.attributeId = value != null ? value : "", e -> e.attributeId).add()
                .append(new KeyedCodec<>("CalculationType", new EnumCodec<>(AttributeModifier.ModifierOp.class)), (effect, value) -> effect.calculationType = value != null ? value : AttributeModifier.ModifierOp.ADDITIVE, effect -> effect.calculationType).add()
                .append(new KeyedCodec<>("Amount", Codec.FLOAT), (effect, value) -> effect.amount = value != null ? value : 0f, effect -> effect.amount).add()
                .append(new KeyedCodec<>("Target", new EnumCodec<>(AttributeModifier.ModifierTarget.class)), (effect, value) -> effect.target = value != null ? value : AttributeModifier.ModifierTarget.VALUE, effect -> effect.target).add()
                .append(new KeyedCodec<>("ApplicationType", new EnumCodec<>(AttributeModifier.ApplicationType.class)), (effect, value) -> effect.applicationType = value != null ? value : AttributeModifier.ApplicationType.PERSISTENT, effect -> effect.applicationType).add()
                .build();
    }
}
