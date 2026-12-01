package me.antir.abilityframework.builtin.ability3.npc.cae;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.validation.Validators;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.decisionmaker.core.EvaluationContext;
import com.hypixel.hytale.server.npc.decisionmaker.core.conditions.base.ScaledCurveCondition;
import me.antir.abilityframework.builtin.attributes.components.EntityAttributeMap;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeValue;

import javax.annotation.Nonnull;

/**
 * CAE condition {@code AttributeValue}: feeds the current value of an AntirAttributes
 * attribute (own or target's) into a scaled response curve — so ability choices can
 * hinge on any framework-defined resource (e.g. an energy pool attribute) exactly like
 * the stock stat conditions do for engine stats.
 *
 * <pre>{@code
 * { "Type": "AttributeValue", "Attribute": "CursedEnergy",
 *   "Curve": { "ResponseCurve": "Linear", "XRange": [0, 200] } }
 * { "Type": "AttributeValue", "Attribute": "Output", "Of": "Target",
 *   "Curve": { "ResponseCurve": "ReverseLinear", "XRange": [0, 100] } }
 * }</pre>
 */
public class AttributeValueCondition extends ScaledCurveCondition
{
    @Nonnull
    public static final BuilderCodec<AttributeValueCondition> CODEC = BuilderCodec.builder(
            AttributeValueCondition.class, AttributeValueCondition::new, ScaledCurveCondition.ABSTRACT_CODEC)
        .documentation("A scaled curve condition over the current value of an AntirAttributes attribute (self or target).")
        .<String>append(new KeyedCodec<>("Attribute", Codec.STRING), (c, s) -> c.attribute = s, c -> c.attribute)
        .documentation("The attribute id to read.")
        .addValidator(Validators.nonNull())
        .addValidator(Validators.nonEmptyString())
        .add()
        .<String>append(new KeyedCodec<>("Of", Codec.STRING), (c, s) -> c.of = s, c -> c.of)
        .documentation("Whose attribute to read: \"Self\" (default) or \"Target\".")
        .add()
        .build();

    private static final int UNRESOLVED = Integer.MIN_VALUE;

    protected String attribute;
    protected String of = "Self";
    /** Resolved lazily — attribute assets may load after CAE assets decode. */
    protected int attributeIndex = UNRESOLVED;

    @Override
    protected double getInput(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                              Ref<EntityStore> target, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                              EvaluationContext context)
    {
        if (attributeIndex == UNRESOLVED)
            attributeIndex = EntityAttributeType.getAssetMap().getIndex(attribute);
        if (attributeIndex < 0) return Double.MAX_VALUE;

        Ref<EntityStore> subject;
        if ("Target".equalsIgnoreCase(of))
        {
            if (target == null || !target.isValid()) return Double.MAX_VALUE;
            subject = target;
        }
        else subject = archetypeChunk.getReferenceTo(selfIndex);

        EntityAttributeMap attributes = commandBuffer.getComponent(subject, EntityAttributeMap.getComponentType());
        if (attributes == null) return Double.MAX_VALUE;
        EntityAttributeValue value = attributes.get(attributeIndex);
        return value != null ? value.getCurrent() : Double.MAX_VALUE;
    }
}
