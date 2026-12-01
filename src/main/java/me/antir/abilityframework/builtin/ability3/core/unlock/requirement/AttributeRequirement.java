package me.antir.abilityframework.builtin.ability3.core.unlock.requirement;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockContext;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockRequirement;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.attributes.components.EntityAttributeMap;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeValue;

/**
 * Met when a caster attribute (AntirAttributes) is within bounds:
 * {"Type": "Attribute", "Attribute": "strength", "AtLeast": 50}.
 */
public class AttributeRequirement implements UnlockRequirement
{
    public static final BuilderCodec<AttributeRequirement> CODEC = BuilderCodec.builder(AttributeRequirement.class, AttributeRequirement::new)
        .append(new KeyedCodec<>("Attribute", Codec.STRING, true), (r, v) -> r.attributeId = v, r -> r.attributeId).add()
        .append(new KeyedCodec<>("AtLeast", Codec.DOUBLE), (r, v) -> r.atLeast = v, r -> r.atLeast).add()
        .append(new KeyedCodec<>("Below", Codec.DOUBLE), (r, v) -> r.below = v, r -> r.below).add()
        .build();

    private String attributeId;
    private int attribute = Integer.MIN_VALUE;
    private Double atLeast;
    private Double below;

    @Override
    public void link(LinkContext ctx)
    {
        if (attributeId == null)
        {
            ctx.error("Attribute requirement is missing its \"Attribute\"");
            return;
        }
        attribute = ctx.assetIndex(EntityAttributeType.getAssetMap(), "entity attribute", "Attribute", attributeId);
        if (atLeast == null && below == null) ctx.error("Attribute requirement needs \"AtLeast\" and/or \"Below\"");
    }

    @Override
    public boolean isMet(UnlockContext ctx)
    {
        EntityAttributeMap attributes = ctx.reader().getComponent(ctx.entity, EntityAttributeMap.getComponentType());
        if (attributes == null) return false;
        EntityAttributeValue value = attributes.get(attribute);
        if (value == null) return false;
        double current = value.getCurrent();
        if (atLeast != null && current < atLeast) return false;
        return below == null || current < below;
    }

    @Override
    public String describe()
    {
        if (attributeId == null) return null;
        if (atLeast != null && below != null) return attributeId + " " + trim(atLeast) + "-" + trim(below);
        if (atLeast != null) return attributeId + " " + trim(atLeast) + "+";
        return below != null ? attributeId + " under " + trim(below) : attributeId;
    }

    private static String trim(double value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value);
    }

    @Override
    public void collectAttributeDependencies(AttributeDependencySink sink)
    {
        // Unlinked (bad id): report unknown rather than a bogus index, so a broken requirement
        // never causes a filter to skip work it should have done.
        if (attribute == Integer.MIN_VALUE) sink.unknown();
        else sink.attribute(attribute);
    }
}
