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
import me.antir.abilityframework.builtin.ability.npc.NpcCastIntent;

import javax.annotation.Nonnull;

/**
 * CAE condition {@code AbilityCharging}: 1 while this NPC is holding an ability button down (its own
 * press, not the running cast, which is {@code AbilityActivity}). Gates {@code ReleaseAbility}; inverted,
 * it guards against starting something else mid-hold.
 *
 * <pre>
 * { "Type": "AbilityCharging", "Ability": "Cursed_Energy_Bolt", "MinHeldSeconds": 1.2 }
 * </pre>
 */
public class AbilityChargingCondition extends SimpleCondition
{
    @Nonnull
    public static final BuilderCodec<AbilityChargingCondition> CODEC = BuilderCodec.builder(
            AbilityChargingCondition.class, AbilityChargingCondition::new, SimpleCondition.ABSTRACT_CODEC)
        .documentation("A condition that evaluates true while this NPC is holding an ability button down.")
        .<String>append(new KeyedCodec<>("Ability", Codec.STRING), (c, s) -> c.ability = s, c -> c.ability)
        .documentation("Only match a hold of this ability (empty matches any).")
        .add()
        .<Double>append(new KeyedCodec<>("MinHeldSeconds", Codec.DOUBLE), (c, d) -> c.minHeldSeconds = d, c -> c.minHeldSeconds)
        .documentation("Only once the button has been down at least this long.")
        .add()
        .build();

    protected String ability = "";
    protected double minHeldSeconds;

    @Override
    protected boolean evaluate(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                               Ref<EntityStore> target, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                               EvaluationContext context)
    {
        NpcCastIntent intent = archetypeChunk.getComponent(selfIndex, NpcCastIntent.getComponentType());
        if (intent == null || !intent.isHolding()) return false;
        if (this.ability != null && !this.ability.isEmpty() && !this.ability.equalsIgnoreCase(intent.abilityId)) return false;
        return intent.heldSeconds >= this.minHeldSeconds;
    }
}
