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
import me.antir.abilityframework.builtin.ability.data.cast.Inputs;
import me.antir.abilityframework.builtin.ability.npc.NpcAbilities;
import me.antir.abilityframework.builtin.ability.npc.NpcCastIntent;

import javax.annotation.Nonnull;

/**
 * CAE condition {@code AbilityReady}: 1 while this press would actually run. Put one beside every
 * {@code CastAbility} option, mirroring its {@code Ability}/{@code Move}/{@code Input}/{@code Slot}.
 * Dispatches the same request as a probe, so every gate answers exactly as for the cast.
 *
 * <pre>
 * { "Type": "AbilityReady", "Ability": "Jab" }
 * { "Type": "AbilityReady", "Ability": "Cursed_Energy_Bolt", "Input": "Secondary" }
 * { "Type": "AbilityReady", "Bar": "Technique", "Slot": 0, "Input": "Primary" }
 * </pre>
 */
public class AbilityReadyCondition extends SimpleCondition
{
    @Nonnull
    public static final BuilderCodec<AbilityReadyCondition> CODEC = BuilderCodec.builder(
            AbilityReadyCondition.class, AbilityReadyCondition::new, SimpleCondition.ABSTRACT_CODEC)
        .documentation("A condition that evaluates true while an ability press would pass every cast gate.")
        .<String>append(new KeyedCodec<>("Ability", Codec.STRING), (c, s) -> c.ability = s, c -> c.ability)
        .documentation("The ability id to check. Omit only when Slot names a loadout slot instead.")
        .add()
        .<String>append(new KeyedCodec<>("Move", Codec.STRING), (c, s) -> c.move = s, c -> c.move)
        .documentation("Check this move by name — mirror whatever the CastAbility option names.")
        .add()
        .<String>append(new KeyedCodec<>("Input", Codec.STRING), (c, s) -> c.inputName = s, c -> c.inputName)
        .documentation("Check the move this button resolves to — mirror the CastAbility option's Input.")
        .add()
        .<Integer>append(new KeyedCodec<>("Slot", Codec.INTEGER), (c, v) -> c.slot = v != null ? v : -1, c -> c.slot < 0 ? null : c.slot)
        .documentation("Check the loadout slot this press would address.")
        .add()
        .<String>append(new KeyedCodec<>("Bar", Codec.STRING), (c, s) -> c.bar = s, c -> c.bar)
        .documentation("The bar a Slot check reads; omit for whichever bar is focused.")
        .add()
        .<Boolean>append(new KeyedCodec<>("Forced", Codec.BOOLEAN), (c, b) -> c.forced = b != null && b, c -> c.forced ? Boolean.TRUE : null)
        .documentation("Check as a forced press (skips the loadout and the learned gate).")
        .add()
        .<Boolean>append(new KeyedCodec<>("WhileCasting", Codec.BOOLEAN), (c, b) -> c.whileCasting = b != null && b, c -> c.whileCasting ? Boolean.TRUE : null)
        .documentation("Answer true even while the NPC is already mid-cast. Off by default, because a brain that "
            + "stomps its own two-second wind-up every time it scores something never commits to anything. Turn it "
            + "on for a press that is genuinely meant to cut across one — a panic dash out of a channel.")
        .add()
        .build();

    protected String ability = "";
    protected String move = "";
    protected String inputName = "";
    protected String bar = "";
    protected int slot = -1;
    protected boolean forced;
    protected boolean whileCasting;

    private transient int input = -1;

    @Override
    protected boolean evaluate(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                               Ref<EntityStore> target, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                               EvaluationContext context)
    {
        if (this.input < 0) this.input = Inputs.indexOf(this.inputName);

        Ref<EntityStore> self = archetypeChunk.getReferenceTo(selfIndex);
        if (!this.whileCasting && NpcAbilities.isBusy(commandBuffer, self)) return false;

        return NpcAbilities.isReady(commandBuffer.getStore(), commandBuffer, self,
            this.ability == null || this.ability.isEmpty() ? null : this.ability,
            this.bar == null || this.bar.isEmpty() ? null : this.bar,
            this.slot >= 0 ? this.slot : NpcCastIntent.AI_SLOT,
            this.input,
            this.move == null || this.move.isEmpty() ? null : this.move,
            this.forced);
    }
}
