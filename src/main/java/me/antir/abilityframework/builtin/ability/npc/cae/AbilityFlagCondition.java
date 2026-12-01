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
import com.hypixel.hytale.server.npc.decisionmaker.core.conditions.base.SimpleCondition;
import me.antir.abilityframework.builtin.ability.components.AbilityDataComponent;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;

import javax.annotation.Nonnull;

/**
 * CAE condition {@code AbilityFlag}: 1 while an entity-scoped ability value is non-zero (a blackboard
 * abilities write and brains read). {@code AbilityValue} is the curve form.
 *
 * <pre>
 * { "Type": "AbilityFlag", "Key": "JustParried" }
 * { "Type": "AbilityFlag", "Key": "Attuned", "TrueValue": 0.0, "FalseValue": 1.0 }
 * </pre>
 */
public class AbilityFlagCondition extends SimpleCondition
{
    @Nonnull
    public static final BuilderCodec<AbilityFlagCondition> CODEC = BuilderCodec.builder(
            AbilityFlagCondition.class, AbilityFlagCondition::new, SimpleCondition.ABSTRACT_CODEC)
        .documentation("A condition that evaluates true while an entity-scoped ability data key is non-zero.")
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

    /** Lazily: an ability file may register its key after the CAE assets decode. */
    private transient DataKey resolved;
    private transient boolean looked;

    @Override
    protected boolean evaluate(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                               Ref<EntityStore> target, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                               EvaluationContext context)
    {
        if (!this.looked)
        {
            this.resolved = AbilityVocabulary.key(this.key);
            this.looked = this.resolved != null;
        }
        Ref<EntityStore> subject = "Target".equalsIgnoreCase(this.of) ? target : archetypeChunk.getReferenceTo(selfIndex);
        if (subject == null || !subject.isValid()) return false;

        // No gen-4 key by that name: an Ability7 status of the same name answers (Blue_Attuned), so a pool keeps
        // reading a flag whichever generation the ability that sets it lives in.
        if (this.resolved == null)
        {
            if (!me.antir.abilityframework.builtin.ability.npc.NpcAbility7.running()) return false;
            int id = me.antir.abilityframework.builtin.ability7.core.Symbols.intern(this.key);
            long now = commandBuffer.getExternalData().getWorld().getTick();
            return me.antir.abilityframework.builtin.ability7.core.status.Statuses.stacks(commandBuffer, subject, id, now) > 0;
        }

        return AbilityApi.dataValue(commandBuffer, subject, this.resolved) != 0.0f;
    }
}
