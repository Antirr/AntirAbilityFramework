package me.antir.abilityframework.builtin.ability3.data.calc;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.Subject;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Reads an engine entity stat: {@code statValue * Scale / Baseline}.
 * {@code {"Type": "Stat", "Stat": "Strength", "Scale": 1.0, "Baseline": 100}} reads as
 * "1.0 at 100 Strength, proportional elsewhere". Returns 0 when the subject has no stat
 * map (compose with {@code Clamp} for a floor).
 */
public class StatCalculator implements Calculator
{
    public static final BuilderCodec<StatCalculator> CODEC = BuilderCodec.builder(StatCalculator.class, StatCalculator::new)
        .append(new KeyedCodec<>("Stat", com.hypixel.hytale.codec.Codec.STRING, true), (c, v) -> c.statId = v, c -> c.statId).add()
        .append(new KeyedCodec<>("Scale", ScaledFloat.CODEC), (c, v) -> c.scale = v, c -> c.scale)
        .documentation("Multiplier on the stat value; scales per level. Default 1.").add()
        .append(new KeyedCodec<>("Baseline", ScaledFloat.CODEC), (c, v) -> c.baseline = v, c -> c.baseline)
        .documentation("The stat value at which the result is exactly Scale. Default 1.").add()
        .append(new KeyedCodec<>("Subject", Subject.CODEC), (c, v) -> c.subject = v, c -> c.subject).add()
        .build();

    private String statId;
    private int stat = Integer.MIN_VALUE;
    private ScaledFloat scale = ScaledFloat.of(1.0f);
    private ScaledFloat baseline = ScaledFloat.of(1.0f);
    private Subject subject = Subject.Caster;

    @Override
    public void link(LinkContext ctx)
    {
        if (statId == null)
        {
            ctx.error("Stat calculator is missing its \"Stat\"");
            return;
        }
        stat = ctx.assetIndex(EntityStatType.getAssetMap(), "entity stat", "Stat", statId);
        scale.resolve(ctx, "Scale");
        baseline.resolve(ctx, "Baseline");
    }

    @Override
    public float compute(AbilityContext ctx, Ref<EntityStore> target)
    {
        EntityStatMap statMap = ctx.commandBuffer.getComponent(subject.resolve(ctx, target), EntityStatMap.getComponentType());
        if (statMap == null) return 0.0f;

        EntityStatValue value = statMap.get(stat);
        if (value == null) return 0.0f;

        float base = ctx.scaled(baseline);
        if (base == 0.0f) base = 1.0f;
        return value.get() * ctx.scaled(scale) / base;
    }
}
