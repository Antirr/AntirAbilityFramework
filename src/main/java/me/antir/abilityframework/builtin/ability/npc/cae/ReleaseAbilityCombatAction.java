package me.antir.abilityframework.builtin.ability.npc.cae;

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
import me.antir.abilityframework.builtin.ability.npc.NpcCastIntent;

import javax.annotation.Nonnull;

/**
 * CAE combat action {@code ReleaseAbility}: lets go of a {@code "Hold": true} press. The phase decides
 * what a release means (fire at the tier reached, hang, or refuse).
 *
 * <pre>
 * { "Type": "ReleaseAbility", "Target": "Self", "Ability": "Cursed_Energy_Bolt",
 *   "Conditions": [ { "Type": "AbilityCharging", "MinHeldSeconds": 1.2 } ] }
 * </pre>
 */
public class ReleaseAbilityCombatAction extends CombatActionOption
{
    @Nonnull
    public static final BuilderCodec<ReleaseAbilityCombatAction> CODEC = BuilderCodec.builder(
            ReleaseAbilityCombatAction.class, ReleaseAbilityCombatAction::new, CombatActionOption.BASE_CODEC)
        .documentation("A combat action that lets go of the ability button this NPC is holding.")
        .<String>append(new KeyedCodec<>("Ability", Codec.STRING), (o, s) -> o.ability = s, o -> o.ability)
        .documentation("Only release a hold of this ability (empty releases whatever is held).")
        .add()
        .build();

    protected String ability = "";

    @Override
    public void execute(int index, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                        @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull ExecutionSupport executionSupport,
                        @Nonnull CombatActionEvaluator evaluator, ValueStore valueStore)
    {
        Ref<EntityStore> ref = archetypeChunk.getReferenceTo(index);
        NpcCastIntent intent = commandBuffer.getComponent(ref, NpcCastIntent.getComponentType());

        if (intent != null && intent.isHolding()
            && (this.ability == null || this.ability.isEmpty() || this.ability.equalsIgnoreCase(intent.abilityId)))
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
                                        @Nonnull CommandBuffer<EntityStore> commandBuffer,
                                        @Nonnull CombatActionEvaluator evaluator)
    {
        return false;
    }
}
