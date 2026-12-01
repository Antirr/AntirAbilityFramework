package me.antir.abilityframework.builtin.ability.npc.cae;

import com.hypixel.hytale.builtin.npccombatactionevaluator.evaluator.CombatActionEvaluator;
import com.hypixel.hytale.builtin.npccombatactionevaluator.evaluator.combatactions.CombatActionOption;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.validation.Validators;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport;
import com.hypixel.hytale.server.npc.valuestore.ValueStore;
import me.antir.abilityframework.builtin.ability.data.actions.state.SetState;

import javax.annotation.Nonnull;

/**
 * CAE combat action {@code SetAbilityState}: switches an ability's stance without casting it (running
 * its {@code OnExit}/{@code OnEnter}). To switch and cast in one go, use {@code CastAbility}'s {@code State}.
 *
 * <pre>
 * { "Type": "SetAbilityState", "Target": "Self", "Ability": "Blue", "State": "Maximum",
 *   "Conditions": [ { "Type": "AbilityState", "Ability": "Blue", "State": "Maximum",
 *                     "TrueValue": 0.0, "FalseValue": 1.0 } ] }
 * </pre>
 */
public class SetAbilityStateCombatAction extends CombatActionOption
{
    @Nonnull
    public static final BuilderCodec<SetAbilityStateCombatAction> CODEC = BuilderCodec.builder(
            SetAbilityStateCombatAction.class, SetAbilityStateCombatAction::new, CombatActionOption.BASE_CODEC)
        .documentation("A combat action that arms one of an ability's stances, running its transitions.")
        .<String>append(new KeyedCodec<>("Ability", Codec.STRING), (o, s) -> o.ability = s, o -> o.ability)
        .documentation("The ability whose stance to change.")
        .addValidator(Validators.nonNull())
        .addValidator(Validators.nonEmptyString())
        .add()
        .<String>append(new KeyedCodec<>("State", Codec.STRING), (o, s) -> o.state = s, o -> o.state)
        .documentation("The stance name to arm, as the ability declares it.")
        .addValidator(Validators.nonNull())
        .addValidator(Validators.nonEmptyString())
        .add()
        .build();

    protected String ability;
    protected String state;

    @Override
    public void execute(int index, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                        @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull ExecutionSupport executionSupport,
                        @Nonnull CombatActionEvaluator evaluator, ValueStore valueStore)
    {
        Ref<EntityStore> ref = archetypeChunk.getReferenceTo(index);
        SetState.arm(commandBuffer, ref, this.ability, this.state,
            commandBuffer.getExternalData().getWorld().getTick(),
            commandBuffer.getExternalData().getWorld().getTps());

        evaluator.completeCurrentAction(commandBuffer, true, true);
        evaluator.clearTimeout();
    }

    @Override
    public boolean isBasicAttackAllowed(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                                        @Nonnull CommandBuffer<EntityStore> commandBuffer,
                                        @Nonnull CombatActionEvaluator evaluator)
    {
        return true;
    }
}
