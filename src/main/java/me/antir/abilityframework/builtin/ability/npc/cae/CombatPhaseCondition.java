package me.antir.abilityframework.builtin.ability.npc.cae;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.decisionmaker.core.EvaluationContext;
import com.hypixel.hytale.server.npc.decisionmaker.core.conditions.base.SimpleCondition;
import me.antir.abilityframework.builtin.ability.npc.CombatPhase;

import javax.annotation.Nonnull;

/**
 * CAE condition {@code CombatPhase}: true while the combat phase latch is within {@code Min..Max}. How a
 * boss's pool changes by phase without forking an ActionSet per phase: gate the option, keep the set.
 *
 * <pre>
 * { "Type": "CombatPhase", "Min": 2 }
 * { "Type": "CombatPhase", "Max": 1, "TrueValue": 1.0, "FalseValue": 0.4 }
 * </pre>
 */
public class CombatPhaseCondition extends SimpleCondition
{
    @Nonnull
    public static final BuilderCodec<CombatPhaseCondition> CODEC = BuilderCodec.builder(
            CombatPhaseCondition.class, CombatPhaseCondition::new, SimpleCondition.ABSTRACT_CODEC)
        .documentation("A condition that evaluates true while this NPC's combat phase is within Min..Max.")
        .<Integer>append(new KeyedCodec<>("Min", Codec.INTEGER), (c, v) -> c.min = v != null ? v : 1, c -> c.min)
        .documentation("Lowest phase that counts. Default 1.")
        .add()
        .<Integer>append(new KeyedCodec<>("Max", Codec.INTEGER), (c, v) -> c.max = v != null ? v : Integer.MAX_VALUE,
            c -> c.max == Integer.MAX_VALUE ? null : c.max)
        .documentation("Highest phase that counts. Default unbounded.")
        .add()
        .build();

    protected int min = 1;
    protected int max = Integer.MAX_VALUE;

    @Override
    protected boolean evaluate(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                               Ref<EntityStore> target, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                               EvaluationContext context)
    {
        int phase = CombatPhase.of(commandBuffer, archetypeChunk.getReferenceTo(selfIndex));
        return phase >= this.min && phase <= this.max;
    }
}
