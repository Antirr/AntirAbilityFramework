package me.antir.abilityframework.builtin.attributes.data.output;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import me.antir.abilityframework.builtin.attributes.api.AttributeService;
import me.antir.abilityframework.builtin.attributes.data.AttributeModifier;
import me.antir.abilityframework.builtin.attributes.data.AttributeModifier.ModifierOp;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;
import me.antir.abilityframework.builtin.attributes.components.EntityAttributeMap;

import javax.annotation.Nonnull;

/**
 * When the source attribute changes, applies a scaled modifier to another {@link EntityAttributeType}.
 *
 * <p>The modifier amount is {@code (newValue + offset) × scale}. Replacing by key is idempotent.
 * Calls {@link EntityAttributeMap#putModifier} directly (not
 * through {@link AttributeService}), so output propagation stops here —
 * cascade depth is naturally 1.
 */
public class AttributeTypeOutput implements IAttributeOutput
{
    public static final BuilderCodec<AttributeTypeOutput> CODEC = BuilderCodec
            .builder(AttributeTypeOutput.class, AttributeTypeOutput::new)
            .append(new KeyedCodec<>("Target", Codec.STRING),
                    (o, v) -> o.target = v != null ? v : "", o -> o.target).add()
            .append(new KeyedCodec<>("Scale", Codec.DOUBLE),
                    (o, v) -> o.scale = v != null ? v : 1.0, o -> o.scale).add()
            .append(new KeyedCodec<>("Offset", Codec.DOUBLE),
                    (o, v) -> o.offset = v != null ? v : 0.0, o -> o.offset).add()
            .append(new KeyedCodec<>("CalculationType", new EnumCodec<>(ModifierOp.class)),
                    (o, v) -> o.op = v != null ? v : ModifierOp.ADDITIVE, o -> o.op).add()
            .build();

    private String     target = "";
    private double     scale  = 1.0;
    private double     offset = 0.0;
    private ModifierOp op     = ModifierOp.ADDITIVE;

    @Override
    public void apply(@Nonnull AttributeOutputContext ctx)
    {
        int targetIndex = EntityAttributeType.getIndexOrDefault(target, -1);
        if (targetIndex < 0) return;

        double amount = (ctx.newValue + offset) * scale;
        // KEEP: a derived modifier is only re-installed when its source attribute next changes, so a
        // death wipe would leave the target sitting at its base until then.
        ctx.map.putModifier(targetIndex, ctx.outputKey(),
                new AttributeModifier(amount, op, AttributeModifier.ModifierTarget.VALUE, AttributeModifier.PersistenceType.KEEP));
        // The target's pending change is recorded by putModifier; AttributeChangeSystem fires its
        // AttributeChangedEvent next tick. No inline event firing here.
    }

    @Override
    public void remove(@Nonnull AttributeOutputContext ctx)
    {
        int targetIndex = EntityAttributeType.getIndexOrDefault(target, -1);
        if (targetIndex < 0) return;
        ctx.map.removeModifier(targetIndex, ctx.outputKey());
    }
}
