package me.antir.abilityframework.builtin.ability.npc.cae;

import me.antir.abilityframework.builtin.ability.api.AbilityApi;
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
import me.antir.abilityframework.builtin.ability.components.AbilityDataComponent;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;

import javax.annotation.Nonnull;

/**
 * CAE condition {@code AbilityValue}: feeds an entity-scoped ability data key into a curve (the amount
 * form of {@code AbilityFlag}).
 *
 * <pre>
 * { "Type": "AbilityValue", "Key": "BlackFlashStreak",
 *   "Curve": { "ResponseCurve": "Linear", "XRange": [0, 4] } }
 * </pre>
 */
public class AbilityValueCondition extends ScaledCurveCondition
{
    @Nonnull
    public static final BuilderCodec<AbilityValueCondition> CODEC = BuilderCodec.builder(
            AbilityValueCondition.class, AbilityValueCondition::new, ScaledCurveCondition.ABSTRACT_CODEC)
        .documentation("A scaled curve condition over an entity-scoped ability data key.")
        .<String>append(new KeyedCodec<>("Key", Codec.STRING), (c, s) -> c.key = s, c -> c.key)
        .documentation("The data key name, exactly as the ability that writes it spelled it.")
        .addValidator(Validators.nonNull())
        .addValidator(Validators.nonEmptyString())
        .add()
        .<String>append(new KeyedCodec<>("Of", Codec.STRING), (c, s) -> c.of = s, c -> c.of)
        .documentation("Whose blackboard to read: Self (default) or Target.")
        .add()
        .build();

    protected String key;
    protected String of = "Self";

    private transient DataKey resolved;
    private transient boolean looked;

    @Override
    protected double getInput(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                              Ref<EntityStore> target, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                              EvaluationContext context)
    {
        if (!this.looked)
        {
            this.resolved = AbilityVocabulary.key(this.key);
            this.looked = this.resolved != null;
        }
        // MAX_VALUE is the engine's "no input"; 0 would be a real reading.
        if (this.resolved == null) return Double.MAX_VALUE;

        Ref<EntityStore> subject = "Target".equalsIgnoreCase(this.of) ? target : archetypeChunk.getReferenceTo(selfIndex);
        if (subject == null || !subject.isValid()) return Double.MAX_VALUE;

        return AbilityApi.dataValue(commandBuffer, subject, this.resolved);
    }
}
