package me.antir.abilityframework.builtin.ability3.npc.cae;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.decisionmaker.core.EvaluationContext;
import com.hypixel.hytale.server.npc.decisionmaker.core.conditions.base.SimpleCondition;
import me.antir.abilityframework.builtin.ability3.npc.NpcAbilities;

import javax.annotation.Nonnull;

/**
 * CAE condition {@code AbilityChanneling}: utility 1 while a channel-shaped cast is
 * sustaining on the NPC. The gate for {@code StopAbility} ("break off the beam")
 * options, or — inverted — for "only start the beam when not already beaming".
 */
public class AbilityChannelingCondition extends SimpleCondition
{
    @Nonnull
    public static final BuilderCodec<AbilityChannelingCondition> CODEC = BuilderCodec.builder(
            AbilityChannelingCondition.class, AbilityChannelingCondition::new, SimpleCondition.ABSTRACT_CODEC)
        .documentation("A condition that evaluates true while this NPC is channeling a framework (AAF) ability.")
        .<String>append(new KeyedCodec<>("Ability", Codec.STRING), (c, s) -> c.ability = s, c -> c.ability)
        .documentation("Only match this ability's channel (empty = any).")
        .add()
        .build();

    protected String ability = "";

    @Override
    protected boolean evaluate(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                               Ref<EntityStore> target, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                               EvaluationContext context)
    {
        return NpcAbilities.isChanneling(commandBuffer, archetypeChunk.getReferenceTo(selfIndex), ability);
    }
}
