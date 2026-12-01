package me.antir.abilityframework.builtin.ability3.npc.cae;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.decisionmaker.core.EvaluationContext;
import com.hypixel.hytale.server.npc.decisionmaker.core.conditions.base.ScaledCurveCondition;
import me.antir.abilityframework.builtin.ability3.npc.power.PowerRatings;

import javax.annotation.Nonnull;

/**
 * CAE condition {@code TargetPowerRatio}: feeds {@code target power / own power} into a
 * scaled response curve. Power comes from the pluggable {@link PowerRatings} registry —
 * the framework contributes health, and game modules add their own axes (grades,
 * resource pools, titles, ...), so "save the big ability for stronger enemies" works
 * against whatever power model the game defines.
 *
 * <pre>{@code
 * // favour this move against targets at or above our own power:
 * { "Type": "TargetPowerRatio", "Curve": { "ResponseCurve": "SimpleLogistic", "XRange": [0.5, 3.0] } }
 * // favour it against clearly WEAKER targets instead:
 * { "Type": "TargetPowerRatio", "Curve": { "ResponseCurve": "SimpleDescendingLogistic", "XRange": [0, 2.0] } }
 * }</pre>
 */
public class TargetPowerRatioCondition extends ScaledCurveCondition
{
    @Nonnull
    public static final BuilderCodec<TargetPowerRatioCondition> CODEC = BuilderCodec.builder(
            TargetPowerRatioCondition.class, TargetPowerRatioCondition::new, ScaledCurveCondition.ABSTRACT_CODEC)
        .documentation("A scaled curve condition over target power divided by own power (PowerRatings registry).")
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
