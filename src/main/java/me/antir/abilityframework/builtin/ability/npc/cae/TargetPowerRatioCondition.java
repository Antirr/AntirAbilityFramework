package me.antir.abilityframework.builtin.ability.npc.cae;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.decisionmaker.core.EvaluationContext;
import com.hypixel.hytale.server.npc.decisionmaker.core.conditions.base.ScaledCurveCondition;
import me.antir.abilityframework.builtin.ability.npc.power.PowerRatings;

import javax.annotation.Nonnull;

/**
 * CAE condition {@code TargetPowerRatio}: feeds {@code target power / own power} into a curve.
 *
 * Power comes from the {@link PowerRatings} registry.
 *
 * <pre>
 * // favour against targets at or above our own weight
 * { "Type": "TargetPowerRatio", "Curve": { "ResponseCurve": "SimpleLogistic", "XRange": [0.5, 3.0] } }
 * // favour against clearly weaker ones
 * { "Type": "TargetPowerRatio", "Curve": { "ResponseCurve": "SimpleDescendingLogistic", "XRange": [0, 2.0] } }
 * </pre>
 */
public class TargetPowerRatioCondition extends ScaledCurveCondition
{
    @Nonnull
    public static final BuilderCodec<TargetPowerRatioCondition> CODEC = BuilderCodec.builder(
            TargetPowerRatioCondition.class, TargetPowerRatioCondition::new, ScaledCurveCondition.ABSTRACT_CODEC)
        .documentation("A scaled curve condition over target power divided by own power (the PowerRatings registry).")
        .build();

    @Override
    protected double getInput(int selfIndex, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                              Ref<EntityStore> target, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                              EvaluationContext context)
    {
        if (target == null || !target.isValid()) return Double.MAX_VALUE;

        double own = PowerRatings.powerOf(archetypeChunk.getReferenceTo(selfIndex), commandBuffer);
        double theirs = PowerRatings.powerOf(target, commandBuffer);
        return theirs / Math.max(own, 0.001);
    }
}
