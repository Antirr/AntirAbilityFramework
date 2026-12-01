package me.antir.abilityframework.builtin.ability3.npc.cae;

import com.hypixel.hytale.builtin.npccombatactionevaluator.evaluator.CombatActionEvaluator;
import com.hypixel.hytale.builtin.npccombatactionevaluator.evaluator.combatactions.CombatActionOption;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport;
import com.hypixel.hytale.server.npc.valuestore.ValueStore;
import me.antir.abilityframework.builtin.ability3.npc.NpcAbilityIntent;

import javax.annotation.Nonnull;

/**
 * CAE combat action {@code ReleaseAbility}: fires the NPC's held charge session NOW
 * with whatever charge has accumulated. Pair with the {@code AbilityCharging}
 * condition (e.g. {@code MinHeldSeconds}) to decide when the moment is right.
 */
public class ReleaseAbilityCombatAction extends CombatActionOption
{
    @Nonnull
    public static final BuilderCodec<ReleaseAbilityCombatAction> CODEC = BuilderCodec.builder(
            ReleaseAbilityCombatAction.class, ReleaseAbilityCombatAction::new, CombatActionOption.BASE_CODEC)
        .documentation("A combat action that releases the NPC's held framework-ability charge, firing the cast now.")
        .<String>append(new KeyedCodec<>("Ability", Codec.STRING), (o, s) -> o.ability = s, o -> o.ability)
        .documentation("Only release a session for this ability (empty = any).")
        .add()
        .build();

    protected String ability = "";

    @Override
    public void execute(int index, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                        @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull ExecutionSupport executionSupport,
                        @Nonnull CombatActionEvaluator evaluator, ValueStore valueStore)
    {
        Ref<EntityStore> ref = archetypeChunk.getReferenceTo(index);
        NpcAbilityIntent intent = commandBuffer.getComponent(ref, NpcAbilityIntent.getComponentType());
        if (intent != null && intent.isCharging()
            && (ability == null || ability.isEmpty() || ability.equalsIgnoreCase(intent.abilityId)))
        {
            intent.releaseRequested = true;
            Ref<EntityStore> target = evaluator.getPrimaryTarget();
            if (target != null) intent.targetRef = target;
        }
        evaluator.completeCurrentAction(commandBuffer, true, true);
        evaluator.clearTimeout();
    }

    @Override
    public boolean isBasicAttackAllowed(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                                        @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull CombatActionEvaluator evaluator)
    {
        return false;
    }
}
