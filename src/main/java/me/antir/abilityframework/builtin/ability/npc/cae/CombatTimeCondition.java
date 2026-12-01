package me.antir.abilityframework.builtin.ability.npc.cae;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.decisionmaker.core.EvaluationContext;
import com.hypixel.hytale.server.npc.decisionmaker.core.conditions.base.ScaledCurveCondition;
import me.antir.abilityframework.builtin.ability.npc.CombatClock;

import javax.annotation.Nonnull;

/**
 * CAE condition {@code CombatTime}: feeds the fight's length in seconds into a curve (escalation without
 * a phase machine). The clock ({@code CombatClock}) resets after {@code ResetSeconds} without an evaluation.
 *
 * <pre>
 * { "Type": "CombatTime", "Curve": { "ResponseCurve": "Linear", "XRange": [0, 30] } }
 * </pre>
 */
public class CombatTimeCondition extends ScaledCurveCondition
{
    @Nonnull
    public static final BuilderCodec<CombatTimeCondition> CODEC = BuilderCodec.builder(
            CombatTimeCondition.class, CombatTimeCondition::new, ScaledCurveCondition.ABSTRACT_CODEC)
        .documentation("A scaled curve condition over the seconds the current fight has been running.")
        .<Double>append(new KeyedCodec<>("ResetSeconds", Codec.DOUBLE), (c, d) -> c.resetSeconds = d, c -> c.resetSeconds)
        .documentation("A gap this long without combat evaluations starts a new fight. Default 6.")
        .add()
        .build();

    protected double resetSeconds = 6.0;

    @Override
    protected double getInput(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                              Ref<EntityStore> target, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                              EvaluationContext context)
    {
        CombatClock clock = archetypeChunk.getComponent(selfIndex, CombatClock.getComponentType());
        return clock != null ? clock.seconds(System.nanoTime(), this.resetSeconds) : Double.MAX_VALUE;
    }

    @Override
    public void setupNPC(@Nonnull Holder<EntityStore> holder)
    {
        holder.ensureComponent(CombatClock.getComponentType());
    }
}
