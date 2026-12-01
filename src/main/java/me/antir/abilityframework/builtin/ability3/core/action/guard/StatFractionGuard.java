package me.antir.abilityframework.builtin.ability3.core.action.guard;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.FailReason;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Guards on a caster stat as a FRACTION of its max, where {@code Stat} guards absolute values.
 *
 * <p>The two are not interchangeable: "am I hurt at all" is {@code Below: 1.0} and holds whatever the
 * caster's max health is, while the absolute form would need a different number per build. Written
 * for selector options, whose has-work test is usually exactly "this bar is not full".
 *
 * <pre>{ "Type": "StatFraction", "Stat": "Health", "Below": 1.0 }
 * { "Type": "StatFraction", "Stat": "Health", "AtLeast": 0.5 }</pre>
 */
public class StatFractionGuard implements Action
{
    public static final BuilderCodec<StatFractionGuard> CODEC = BuilderCodec.builder(StatFractionGuard.class, StatFractionGuard::new)
        .append(new KeyedCodec<>("Stat", Codec.STRING, true), (g, v) -> g.statId = v, g -> g.statId).add()
        .append(new KeyedCodec<>("AtLeast", ScaledFloat.CODEC), (g, v) -> g.atLeast = v, g -> g.atLeast)
        .documentation("Inclusive lower bound on value/max (0..1).").add()
        .append(new KeyedCodec<>("Below", ScaledFloat.CODEC), (g, v) -> g.below = v, g -> g.below)
        .documentation("Exclusive upper bound on value/max. Below: 1.0 = \"not full\".").add()
        .build();

    private String statId;
    private int stat = Integer.MIN_VALUE;
    private ScaledFloat atLeast;
    private ScaledFloat below;

    @Override
    public boolean sideEffectFree() {
        return true;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (statId == null || statId.isBlank())
        {
            ctx.error("StatFraction needs a \"Stat\"");
            return;
        }
        stat = EntityStatType.getAssetMap().getIndex(statId);
        if (stat == Integer.MIN_VALUE) ctx.error("StatFraction: unknown stat '" + statId + "'");
        if (atLeast == null && below == null) ctx.error("StatFraction needs an \"AtLeast\" or a \"Below\"");
        if (atLeast != null) atLeast.resolve(ctx, "AtLeast");
        if (below != null) below.resolve(ctx, "Below");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (stat == Integer.MIN_VALUE || ctx.caster == null || !ctx.caster.isValid()) return;

        EntityStatMap statMap = ctx.commandBuffer.getComponent(ctx.caster, EntityStatMap.getComponentType());
        EntityStatValue value = statMap != null ? statMap.get(stat) : null;
        if (value == null || value.getMax() <= 0f)
        {
            ctx.fail(FailReason.GUARD, "StatFraction");
            return;
        }

        float fraction = value.get() / value.getMax();
        if (atLeast != null && fraction < ctx.scaled(atLeast)) ctx.fail(FailReason.GUARD, "StatFraction");
        else if (below != null && fraction >= ctx.scaled(below)) ctx.fail(FailReason.GUARD, "StatFraction");
    }
}
