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
import com.hypixel.hytale.server.npc.decisionmaker.core.conditions.base.SimpleCondition;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.npc.NpcAbilities;

import javax.annotation.Nonnull;

/**
 * CAE condition {@code AbilityReady}: utility 1 when the framework ability would pass
 * the universal cast gates right now (learned/castable unless {@code Forced}, lane
 * free, no charge session in flight, cooldown charge available), else 0. Put this on
 * every {@code CastAbility} option so the evaluator never picks a dead cast.
 */
public class AbilityReadyCondition extends SimpleCondition
{
    @Nonnull
    public static final BuilderCodec<AbilityReadyCondition> CODEC = BuilderCodec.builder(
            AbilityReadyCondition.class, AbilityReadyCondition::new, SimpleCondition.ABSTRACT_CODEC)
        .documentation("A condition that evaluates true while a framework (AAF) ability is castable by this NPC.")
        .<String>append(new KeyedCodec<>("Ability", Codec.STRING), (c, s) -> c.ability = s, c -> c.ability)
        .documentation("The framework ability id to check.")
        .addValidator(Validators.nonNull())
        .addValidator(Validators.nonEmptyString())
        .add()
        .<String>append(new KeyedCodec<>("Move", Codec.STRING), (c, s) -> c.move = s, c -> c.move)
        .documentation("Check one authored move's gates (lane + its own cooldown pool) instead of the main timeline's.")
        .add()
        .<String>append(new KeyedCodec<>("Slot", Codec.STRING), (c, s) -> c.slot = s, c -> c.slot)
        .documentation("Check whatever this input slot resolves to right now instead of a fixed Move — the readiness "
                + "twin of CastAbility's Slot. Wins over Move when both are set; false when the slot resolves to nothing.")
        .add()
        .<Boolean>append(new KeyedCodec<>("Forced", Codec.BOOLEAN), (c, b) -> c.forced = b, c -> c.forced)
        .documentation("Check as a forced cast (skips the learned/unlock gate).")
        .add()
        .build();

    protected String ability;
    protected String move = "";
    protected String slot = "";
    protected boolean forced;

    @Override
    protected boolean evaluate(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                               Ref<EntityStore> target, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                               EvaluationContext context)
    {
        Ref<EntityStore> self = archetypeChunk.getReferenceTo(selfIndex);
        String moveName = move != null ? move : "";
        if (slot != null && !slot.isEmpty())
        {
            AbilityProgram.Move resolved = NpcAbilities.slotMove(commandBuffer.getStore(), commandBuffer, self, ability, slot);
            if (resolved == null) return false; // dead slot — a press would do nothing
            moveName = resolved.name;
        }
        return NpcAbilities.isReady(commandBuffer.getStore(), self, ability, moveName, forced);
    }
}
