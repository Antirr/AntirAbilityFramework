package me.antir.abilityframework.builtin.ability.npc.cae;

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
import java.util.OptionalDouble;

/**
 * CAE condition {@code AttributeValue}: feeds a framework attribute (self or target) into a curve; the
 * stock stat conditions only read engine stats.
 *
 * <pre>
 * { "Type": "AttributeValue", "Attribute": "CursedEnergy", "Read": "Percent",
 *   "Curve": "Linear" }
 * { "Type": "AttributeValue", "Attribute": "Output", "Of": "Target",
 *   "Curve": { "ResponseCurve": "ReverseLinear", "XRange": [0, 100] } }
 * </pre>
 */
public class AttributeValueCondition extends ScaledCurveCondition
{
    @Nonnull
    public static final BuilderCodec<AttributeValueCondition> CODEC = BuilderCodec.builder(
            AttributeValueCondition.class, AttributeValueCondition::new, ScaledCurveCondition.ABSTRACT_CODEC)
        .documentation("A scaled curve condition over a framework attribute, on Self or the Target.")
        .<String>append(new KeyedCodec<>("Attribute", Codec.STRING), (c, s) -> c.attribute = s, c -> c.attribute)
        .documentation("The attribute id to read.")
        .addValidator(Validators.nonNull())
        .addValidator(Validators.nonEmptyString())
        .add()
        .<String>append(new KeyedCodec<>("Of", Codec.STRING), (c, s) -> c.of = s, c -> c.of)
        .documentation("Whose attribute to read: Self (default) or Target.")
        .add()
        .<String>append(new KeyedCodec<>("Read", Codec.STRING), (c, s) -> c.read = s, c -> c.read)
        .documentation("Current (default) for the effective value, or Percent for 0..1 of its bound — which is what a "
            + "curve authored against \"how full is the tank\" wants, and what keeps one curve working across roles "
            + "whose pools differ by an order of magnitude.")
        .add()
        .build();

    private static final int UNRESOLVED = Integer.MIN_VALUE;

    protected String attribute;
    protected String of = "Self";
    protected String read = "Current";

    /** Lazily: attribute assets may load after the CAE files decode. */
    protected transient int attributeIndex = UNRESOLVED;

    @Override
    protected double getInput(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                              Ref<EntityStore> target, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                              EvaluationContext context)
    {
        if (this.attributeIndex == UNRESOLVED)
            this.attributeIndex = EntityAttributeType.getAssetMap().getIndex(this.attribute);
        if (this.attributeIndex < 0) return Double.MAX_VALUE;

        Ref<EntityStore> subject = "Target".equalsIgnoreCase(this.of) ? target : archetypeChunk.getReferenceTo(selfIndex);
        if (subject == null || !subject.isValid()) return Double.MAX_VALUE;

        EntityAttributeMap attributes = commandBuffer.getComponent(subject, EntityAttributeMap.getComponentType());
        if (attributes == null) return Double.MAX_VALUE;

        EntityAttributeValue value = attributes.get(this.attributeIndex);
        if (value == null) return Double.MAX_VALUE;

        if (!"Percent".equalsIgnoreCase(this.read)) return value.getCurrent();

        OptionalDouble percent = value.asPercent();
        return percent.isPresent() ? percent.getAsDouble() : Double.MAX_VALUE;
    }
}
