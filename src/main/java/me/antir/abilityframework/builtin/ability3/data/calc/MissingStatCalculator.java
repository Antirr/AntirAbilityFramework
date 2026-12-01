package me.antir.abilityframework.builtin.ability3.data.calc;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.Subject;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * The missing fraction of a stat: {@code 1 - current / max}, in [0, 1]. Defaults to the
 * target's missing Health — the classic execute-style scaling
 * ({@code {"Type": "MissingStat"}} on a damage calculator deals more to wounded targets).
 */
public class MissingStatCalculator implements Calculator
{
    public static final BuilderCodec<MissingStatCalculator> CODEC = BuilderCodec.builder(MissingStatCalculator.class, MissingStatCalculator::new)
        .append(new KeyedCodec<>("Stat", com.hypixel.hytale.codec.Codec.STRING), (c, v) -> c.statId = v, c -> c.statId)
        .documentation("Stat to read; default Health.").add()
        .append(new KeyedCodec<>("Subject", Subject.CODEC), (c, v) -> c.subject = v, c -> c.subject).add()
        .build();

    private String statId = "Health";
    private int stat = Integer.MIN_VALUE;
    private Subject subject = Subject.Target;

    @Override
    public void link(LinkContext ctx)
    {
        stat = ctx.assetIndex(EntityStatType.getAssetMap(), "entity stat", "Stat", statId);
    }

    @Override
    public float compute(AbilityContext ctx, Ref<EntityStore> target)
    {
        EntityStatMap statMap = ctx.commandBuffer.getComponent(subject.resolve(ctx, target), EntityStatMap.getComponentType());
        if (statMap == null) return 0.0f;

        EntityStatValue value = statMap.get(stat);
        if (value == null || value.getMax() <= 0.0f) return 0.0f;

        float missing = 1.0f - value.get() / value.getMax();
        return Math.clamp(missing, 0.0f, 1.0f);
    }
}
