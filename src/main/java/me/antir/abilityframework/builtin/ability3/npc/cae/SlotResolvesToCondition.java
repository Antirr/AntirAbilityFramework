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
 * CAE condition {@code SlotResolvesTo}: utility 1 when pressing {@code Slot} on {@code Ability}
 * would currently cast {@code Move}, else 0. The disambiguator for self-swapping abilities —
 * a slot press is a single action whose MEANING changes, so scoring the two halves apart needs
 * a read of what the slot means right now.
 *
 * <p>The domain case: {@code Use} resolves to Summon while no dome stands and to Unsummon once
 * one does (Summon's SetMoveSlot writes the override). Gate the open option on
 * {@code Move: "Summon"} and the retract option on {@code Move: "Unsummon"} and both can sit in
 * the same ActionSet pressing the same slot, each scored on its own terms.
 *
 * <p>Cheap where it matters: identical to what the press itself will do a moment later
 * (one component fetch plus an int compare in the common no-override case), and it never
 * evaluates a guard or a cost — see {@code AbilityActivator.resolveMove}.
 *
 * <pre>{ "Type": "SlotResolvesTo", "Ability": "Endless_Field", "Slot": "Use", "Move": "Summon" }</pre>
 */
public class SlotResolvesToCondition extends SimpleCondition
{
    @Nonnull
    public static final BuilderCodec<SlotResolvesToCondition> CODEC = BuilderCodec.builder(
            SlotResolvesToCondition.class, SlotResolvesToCondition::new, SimpleCondition.ABSTRACT_CODEC)
        .documentation("A condition that evaluates true when pressing an input slot would cast a named move.")
        .<String>append(new KeyedCodec<>("Ability", Codec.STRING), (c, s) -> c.ability = s, c -> c.ability)
        .documentation("The framework ability id owning the slot.")
        .addValidator(Validators.nonNull())
        .addValidator(Validators.nonEmptyString())
        .add()
        .<String>append(new KeyedCodec<>("Slot", Codec.STRING), (c, s) -> c.slot = s, c -> c.slot)
        .documentation("The input slot to resolve (Use, Primary, Secondary, ...).")
        .addValidator(Validators.nonNull())
        .addValidator(Validators.nonEmptyString())
        .add()
        .<String>append(new KeyedCodec<>("Move", Codec.STRING), (c, s) -> c.move = s, c -> c.move)
        .documentation("The move name to match; empty matches ANY move (i.e. the slot resolves to something at all).")
        .add()
        .build();

    protected String ability;
    protected String slot;
    protected String move = "";

    @Override
    protected boolean evaluate(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                               Ref<EntityStore> target, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                               EvaluationContext context)
    {
        AbilityProgram.Move resolved = NpcAbilities.slotMove(commandBuffer.getStore(), commandBuffer,
            archetypeChunk.getReferenceTo(selfIndex), ability, slot);
        if (resolved == null) return false;
        return move == null || move.isEmpty() || move.equals(resolved.name);
    }
}
