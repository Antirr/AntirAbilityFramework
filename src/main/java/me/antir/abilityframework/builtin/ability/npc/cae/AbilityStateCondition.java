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
import com.hypixel.hytale.server.npc.decisionmaker.core.conditions.base.SimpleCondition;
import me.antir.abilityframework.builtin.ability.npc.NpcAbilities;

import javax.annotation.Nonnull;

/**
 * CAE condition {@code AbilityState}: 1 while an ability's armed stance is {@code State}. When pairing
 * with {@code SetAbilityState}, gate the switch on not already being in the stance, or it re-arms.
 *
 * <pre>
 * { "Type": "AbilityState", "Ability": "Blue", "State": "Maximum" }
 * </pre>
 */
public class AbilityStateCondition extends SimpleCondition
{
    @Nonnull
    public static final BuilderCodec<AbilityStateCondition> CODEC = BuilderCodec.builder(
            AbilityStateCondition.class, AbilityStateCondition::new, SimpleCondition.ABSTRACT_CODEC)
        .documentation("A condition that evaluates true while an ability's armed stance matches.")
        .<String>append(new KeyedCodec<>("Ability", Codec.STRING), (c, s) -> c.ability = s, c -> c.ability)
        .documentation("The ability whose stance to read.")
        .addValidator(Validators.nonNull())
        .addValidator(Validators.nonEmptyString())
        .add()
        .<String>append(new KeyedCodec<>("State", Codec.STRING), (c, s) -> c.state = s, c -> c.state)
        .documentation("The stance name to match, as the ability declares it.")
        .addValidator(Validators.nonNull())
        .addValidator(Validators.nonEmptyString())
        .add()
        .<String>append(new KeyedCodec<>("Of", Codec.STRING), (c, s) -> c.of = s, c -> c.of)
        .documentation("Whose stance to read: Self (default) or Target.")
        .add()
        .build();

    protected String ability;
    protected String state;
    protected String of = "Self";

    @Override
    protected boolean evaluate(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                               Ref<EntityStore> target, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                               EvaluationContext context)
    {
        Ref<EntityStore> subject = "Target".equalsIgnoreCase(this.of) ? target : archetypeChunk.getReferenceTo(selfIndex);
        return this.state.equals(NpcAbilities.stateOf(commandBuffer, subject, this.ability));
    }
}
