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
import me.antir.abilityframework.builtin.ability3.npc.NpcAbilityIntent;

import javax.annotation.Nonnull;

/**
 * CAE condition {@code AbilityCharging}: utility 1 while the NPC has an active charge
 * session (optionally for one ability / past a minimum held time). The gate for
 * {@code ReleaseAbility}/{@code StopAbility} options — and, inverted via
 * {@code TrueValue}/{@code FalseValue}, a "don't start something else mid-hold" guard.
 */
public class AbilityChargingCondition extends SimpleCondition
{
    @Nonnull
    public static final BuilderCodec<AbilityChargingCondition> CODEC = BuilderCodec.builder(
            AbilityChargingCondition.class, AbilityChargingCondition::new, SimpleCondition.ABSTRACT_CODEC)
        .documentation("A condition that evaluates true while this NPC is charging a framework (AAF) ability.")
        .<String>append(new KeyedCodec<>("Ability", Codec.STRING), (c, s) -> c.ability = s, c -> c.ability)
        .documentation("Only match a session for this ability (empty = any).")
        .add()
        .<Double>append(new KeyedCodec<>("MinHeldSeconds", Codec.DOUBLE), (c, d) -> c.minHeldSeconds = d, c -> c.minHeldSeconds)
        .documentation("Only match once at least this much charge has accumulated.")
        .add()
        .build();

    protected String ability = "";
    protected double minHeldSeconds;

    @Override
    protected boolean evaluate(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                               Ref<EntityStore> target, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                               EvaluationContext context)
    {
        NpcAbilityIntent intent = archetypeChunk.getComponent(selfIndex, NpcAbilityIntent.getComponentType());
        if (intent == null || !intent.isCharging()) return false;
        if (ability != null && !ability.isEmpty() && !ability.equalsIgnoreCase(intent.abilityId)) return false;
        return intent.heldSeconds >= minHeldSeconds;
    }
}
