package me.antir.abilityframework.builtin.ability3.data.calc;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.Subject;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.attributes.components.EntityAttributeMap;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeValue;

/**
 * Reads an AntirAttributes attribute: {@code attributeValue * Scale / Baseline}.
 * Same shape and semantics as {@link StatCalculator}, but against
 * {@code EntityAttributeMap}. Returns 0 when the subject has no attribute map.
 */
public class AttributeCalculator implements Calculator
{
    public static final BuilderCodec<AttributeCalculator> CODEC = BuilderCodec.builder(AttributeCalculator.class, AttributeCalculator::new)
        .append(new KeyedCodec<>("Attribute", com.hypixel.hytale.codec.Codec.STRING, true), (c, v) -> c.attributeId = v, c -> c.attributeId).add()
        .append(new KeyedCodec<>("Scale", ScaledFloat.CODEC), (c, v) -> c.scale = v, c -> c.scale)
        .documentation("Multiplier on the attribute value; scales per level. Default 1.").add()
        .append(new KeyedCodec<>("Baseline", ScaledFloat.CODEC), (c, v) -> c.baseline = v, c -> c.baseline)
        .documentation("The attribute value at which the result is exactly Scale. Default 1.").add()
        .append(new KeyedCodec<>("Subject", Subject.CODEC), (c, v) -> c.subject = v, c -> c.subject).add()
        .build();

    private String attributeId;
    private int attribute = Integer.MIN_VALUE;
    private ScaledFloat scale = ScaledFloat.of(1.0f);
    private ScaledFloat baseline = ScaledFloat.of(1.0f);
    private Subject subject = Subject.Caster;

    @Override
    public void link(LinkContext ctx)
    {
        if (attributeId == null)
        {
            ctx.error("Attribute calculator is missing its \"Attribute\"");
            return;
        }
        attribute = ctx.assetIndex(EntityAttributeType.getAssetMap(), "entity attribute", "Attribute", attributeId);
        scale.resolve(ctx, "Scale");
        baseline.resolve(ctx, "Baseline");
    }

    @Override
    public float compute(AbilityContext ctx, Ref<EntityStore> target)
    {
        EntityAttributeMap attributeMap = ctx.commandBuffer.getComponent(subject.resolve(ctx, target), EntityAttributeMap.getComponentType());
        if (attributeMap == null) return 0.0f;

        EntityAttributeValue value = attributeMap.get(attribute);
        if (value == null) return 0.0f;

        float base = ctx.scaled(baseline);
        if (base == 0.0f) base = 1.0f;
        return (float) value.getCurrent() * ctx.scaled(scale) / base;
    }
}
