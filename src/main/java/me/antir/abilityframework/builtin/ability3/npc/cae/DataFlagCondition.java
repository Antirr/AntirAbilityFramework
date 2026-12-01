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
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;

import javax.annotation.Nonnull;

/**
 * CAE condition {@code DataFlag}: true while the AbilityData blackboard flag is set on
 * the NPC ({@code Of: "Self"}, default) or the evaluation target. Invert via
 * TrueValue/FalseValue — the gate for one-shot setup casts like Pull Orb's Attune
 * toggle ("cast only while NOT already attuned").
 */
public class DataFlagCondition extends SimpleCondition
{
    @Nonnull
    public static final BuilderCodec<DataFlagCondition> CODEC = BuilderCodec.builder(
            DataFlagCondition.class, DataFlagCondition::new, SimpleCondition.ABSTRACT_CODEC)
        .documentation("A condition that evaluates true while an AbilityData blackboard flag is set on Self (default) or the Target.")
        .<String>append(new KeyedCodec<>("Flag", Codec.STRING), (c, s) -> c.flag = s, c -> c.flag)
        .documentation("The flag name (verbatim, as SetFlag wrote it).")
        .add()
        .<String>append(new KeyedCodec<>("Of", Codec.STRING), (c, s) -> c.of = s, c -> c.of)
        .documentation("Whose blackboard to check: Self (default) or Target.")
        .add()
        .build();

    protected String flag = "";
    protected String of = "Self";

    private transient int key = -1;

    @Override
    protected boolean evaluate(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                               Ref<EntityStore> target, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                               EvaluationContext context)
    {
        if (flag == null || flag.isEmpty()) return false;
        if (key < 0) key = DataKeys.intern(flag);
        Ref<EntityStore> subject = of != null && of.equalsIgnoreCase("Target")
            ? target : archetypeChunk.getReferenceTo(selfIndex);
        return AbilityData.hasFlag(commandBuffer, subject, key);
    }
}
