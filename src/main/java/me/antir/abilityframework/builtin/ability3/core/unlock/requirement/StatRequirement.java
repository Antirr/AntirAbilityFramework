package me.antir.abilityframework.builtin.ability3.core.unlock.requirement;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockContext;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockRequirement;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Met when a caster stat is within bounds: {"Type": "Stat", "Stat": "Health", "Below": 20}.
 * The persistent-gate workhorse — put it in {@code Unlock.Sustain} for an ability that is only
 * usable while the stat holds (and re-locks when it doesn't).
 */
public class StatRequirement implements UnlockRequirement
{
    public static final BuilderCodec<StatRequirement> CODEC = BuilderCodec.builder(StatRequirement.class, StatRequirement::new)
        .append(new KeyedCodec<>("Stat", Codec.STRING, true), (r, v) -> r.statId = v, r -> r.statId).add()
        .append(new KeyedCodec<>("AtLeast", Codec.DOUBLE), (r, v) -> r.atLeast = v, r -> r.atLeast).add()
        .append(new KeyedCodec<>("Below", Codec.DOUBLE), (r, v) -> r.below = v, r -> r.below).add()
        .build();

    private String statId;
    private int stat = Integer.MIN_VALUE;
    private Double atLeast;
    private Double below;

    @Override
    public void link(LinkContext ctx)
    {
        if (statId == null)
        {
            ctx.error("Stat requirement is missing its \"Stat\"");
            return;
        }
        stat = ctx.assetIndex(EntityStatType.getAssetMap(), "entity stat", "Stat", statId);
        if (atLeast == null && below == null) ctx.error("Stat requirement needs \"AtLeast\" and/or \"Below\"");
    }

    @Override
    public boolean isMet(UnlockContext ctx)
    {
        EntityStatMap stats = ctx.reader().getComponent(ctx.entity, EntityStatMap.getComponentType());
        if (stats == null) return false;
        EntityStatValue value = stats.get(stat);
        if (value == null) return false;
        float current = value.get();
        if (atLeast != null && current < atLeast) return false;
        return below == null || current < below;
    }

    @Override
    public void collectAttributeDependencies(AttributeDependencySink sink) {
        sink.none(); // reads no entity attributes
    }
}