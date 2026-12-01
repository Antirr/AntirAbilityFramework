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
import me.antir.abilityframework.builtin.ability3.npc.NpcAbilities;
import me.antir.abilityframework.builtin.ability3.npc.NpcAbilityIntent;

import javax.annotation.Nonnull;

/**
 * CAE combat action {@code StopAbility}: cancels the NPC's charge session WITHOUT
 * firing and/or completes running channels (their Execute still runs). Use with
 * conditions like {@code AbilityChanneling}/{@code TargetDistance} to author "break
 * off the beam when the target escapes" decisions.
 */
public class StopAbilityCombatAction extends CombatActionOption
{
    @Nonnull
    public static final BuilderCodec<StopAbilityCombatAction> CODEC = BuilderCodec.builder(
            StopAbilityCombatAction.class, StopAbilityCombatAction::new, CombatActionOption.BASE_CODEC)
        .documentation("A combat action that cancels the NPC's framework-ability charge and/or ends its running channels.")
        .<String>append(new KeyedCodec<>("Ability", Codec.STRING), (o, s) -> o.ability = s, o -> o.ability)
        .documentation("Only stop this ability (empty = any).")
        .add()
        .<Boolean>append(new KeyedCodec<>("StopCharge", Codec.BOOLEAN), (o, b) -> o.stopCharge = b, o -> o.stopCharge)
        .documentation("Cancel a matching charge session without firing. Default true.")
        .add()
        .<Boolean>append(new KeyedCodec<>("StopChannels", Codec.BOOLEAN), (o, b) -> o.stopChannels = b, o -> o.stopChannels)
        .documentation("Complete matching running channels. Default true.")
        .add()
        .build();

    protected String ability = "";
    protected boolean stopCharge = true;
    protected boolean stopChannels = true;

    @Override
    public void execute(int index, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                        @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull ExecutionSupport executionSupport,
                        @Nonnull CombatActionEvaluator evaluator, ValueStore valueStore)
    {
        Ref<EntityStore> ref = archetypeChunk.getReferenceTo(index);
        String filter = ability != null ? ability : "";
        if (stopCharge)
        {
            NpcAbilityIntent intent = commandBuffer.getComponent(ref, NpcAbilityIntent.getComponentType());
            if (intent != null && intent.isActive()
                && (filter.isEmpty() || filter.equalsIgnoreCase(intent.abilityId)))
                intent.clear();
        }
        if (stopChannels)
            NpcAbilities.endChannels(commandBuffer, ref, filter, commandBuffer.getExternalData().getWorld().getTick());
        evaluator.completeCurrentAction(commandBuffer, true, true);
        evaluator.clearTimeout();
    }

    @Override
    public boolean isBasicAttackAllowed(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                                        @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull CombatActionEvaluator evaluator)
    {
        return true;
    }
}
