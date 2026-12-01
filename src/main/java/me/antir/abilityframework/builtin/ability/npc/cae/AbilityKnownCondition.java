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
 * CAE condition {@code AbilityKnown}: 1 while the entity has the ability in its library, at
 * {@code MinLevel} or better. Not a cast gate (use {@code AbilityReady}); for role membership and what
 * a target is capable of.
 *
 * <pre>
 * { "Type": "AbilityKnown", "Ability": "Domain_Field", "Of": "Target" }
 * { "Type": "AbilityKnown", "Ability": "Reverse_Technique", "MinLevel": 5 }
 * </pre>
 */
public class AbilityKnownCondition extends SimpleCondition
{
    @Nonnull
    public static final BuilderCodec<AbilityKnownCondition> CODEC = BuilderCodec.builder(
            AbilityKnownCondition.class, AbilityKnownCondition::new, SimpleCondition.ABSTRACT_CODEC)
        .documentation("A condition that evaluates true while an entity has learned an ability, at a minimum level.")
        .<String>append(new KeyedCodec<>("Ability", Codec.STRING), (c, s) -> c.ability = s, c -> c.ability)
        .documentation("The ability id to look for.")
        .addValidator(Validators.nonNull())
        .addValidator(Validators.nonEmptyString())
        .add()
        .<Integer>append(new KeyedCodec<>("MinLevel", Codec.INTEGER), (c, v) -> c.minLevel = v != null ? v : 1, c -> c.minLevel)
        .documentation("Only match at this level or above. Default 1.")
        .add()
        .<String>append(new KeyedCodec<>("Of", Codec.STRING), (c, s) -> c.of = s, c -> c.of)
        .documentation("Whose library to read: Self (default) or Target.")
        .add()
        .build();

    protected String ability;
    protected int minLevel = 1;
    protected String of = "Self";

    @Override
    protected boolean evaluate(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                               Ref<EntityStore> target, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                               EvaluationContext context)
    {
        Ref<EntityStore> subject = "Target".equalsIgnoreCase(this.of) ? target : archetypeChunk.getReferenceTo(selfIndex);
        return NpcAbilities.levelOf(commandBuffer, subject, this.ability) >= Math.max(1, this.minLevel);
    }
}
