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
 * CAE combat action {@code StopAbility}: break off what the NPC is doing. Both on by default:
 * <ul>
 * <li>{@code Cancel}: abandon a held press, so a charge aborts instead of firing (unlike
 *     {@code ReleaseAbility}).</li>
 * <li>{@code Interrupt}: end a running cast with its teardown. Honours {@code "Interruptable": false}
 *     unless {@code Force}.</li>
 * </ul>
 *
 * <pre>
 * { "Type": "StopAbility", "Target": "Self", "Ability": "Reverse_Technique",
 *   "Conditions": [ { "Type": "AbilityActivity", "Of": "Self", "Ability": "Reverse_Technique" } ] }
 * </pre>
 */
public class StopAbilityCombatAction extends CombatActionOption
{
    @Nonnull
    public static final BuilderCodec<StopAbilityCombatAction> CODEC = BuilderCodec.builder(
            StopAbilityCombatAction.class, StopAbilityCombatAction::new, CombatActionOption.BASE_CODEC)
        .documentation("A combat action that cancels the NPC's held press and/or interrupts its running cast.")
        .<String>append(new KeyedCodec<>("Ability", Codec.STRING), (o, s) -> o.ability = s, o -> o.ability)
        .documentation("Only stop this ability (empty stops whatever is running).")
        .add()
        .<Boolean>append(new KeyedCodec<>("Cancel", Codec.BOOLEAN), (o, b) -> o.cancel = b == null || b, o -> o.cancel ? null : Boolean.FALSE)
        .documentation("Abandon a held press, so a charge aborts instead of firing. Default true.")
        .add()
        .<Boolean>append(new KeyedCodec<>("Interrupt", Codec.BOOLEAN), (o, b) -> o.interrupt = b == null || b, o -> o.interrupt ? null : Boolean.FALSE)
        .documentation("End a cast that is already running, teardown and all. Default true.")
        .add()
        .<Boolean>append(new KeyedCodec<>("Force", Codec.BOOLEAN), (o, b) -> o.force = b != null && b, o -> o.force ? Boolean.TRUE : null)
        .documentation("Interrupt even a phase that declared itself uninterruptable. Default false.")
        .add()
        .build();

    protected String ability = "";
    protected boolean cancel = true;
    protected boolean interrupt = true;
    protected boolean force;

    @Override
    public void execute(int index, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                        @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull ExecutionSupport executionSupport,
                        @Nonnull CombatActionEvaluator evaluator, ValueStore valueStore)
    {
        Ref<EntityStore> ref = archetypeChunk.getReferenceTo(index);
        String filter = this.ability != null ? this.ability : "";

        // Posted to the mailbox: it owns the press slot, and the teardown needs the intent system's buffer.
        NpcCastIntent intent = commandBuffer.ensureAndGetComponent(ref, NpcCastIntent.getComponentType());

        if (this.cancel && intent.isActive()
            && (filter.isEmpty() || filter.equalsIgnoreCase(intent.abilityId)))
        {
            intent.cancelRequested = true;
            // Not yet pressed: drop it outright.
            if (!intent.pressed) intent.clear();
        }

        if (this.interrupt)
        {
            intent.interruptRequested = true;
            intent.interruptAbility = filter;
            intent.interruptForce = this.force;
        }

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

    @Override
    public void setupNPC(@Nonnull com.hypixel.hytale.component.Holder<EntityStore> holder)
    {
        super.setupNPC(holder);
        holder.ensureComponent(NpcCastIntent.getComponentType());
    }
}
