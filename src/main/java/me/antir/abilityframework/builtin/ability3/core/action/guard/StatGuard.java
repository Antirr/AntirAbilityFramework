package me.antir.abilityframework.builtin.ability3.core.action.guard;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.util.StatReads;
import me.antir.abilityframework.builtin.ability3.data.FailReason;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/** Guards on a caster stat against per-level bounds: {"Type": "Stat", "Stat": "Stamina", "AtLeast": 10}. */
public class StatGuard implements Action
{
    public static final BuilderCodec<StatGuard> CODEC;

    // The authored id (JSON or code); interned to the index in link.
    private String statId;
    private int stat = Integer.MIN_VALUE;
    private ScaledFloat atLeast;
    private ScaledFloat below;

    public StatGuard() {}

    public StatGuard(String statName, ScaledFloat atLeast, ScaledFloat below)
    {
        this.statId = statName;
        this.atLeast = atLeast;
        this.below = below;
    }

    @Override
    public boolean sideEffectFree() {
        return true;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (statId == null)
        {
            ctx.error("Stat guard is missing its \"Stat\"");
            return;
        }
        stat = ctx.assetIndex(EntityStatType.getAssetMap(), "entity stat", "Stat", statId);

        if (atLeast != null) atLeast.resolve(ctx, "AtLeast");
        if (below != null) below.resolve(ctx, "Below");
        if (atLeast == null && below == null) ctx.error("Stat guard needs \"AtLeast\" and/or \"Below\"");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        float current = StatReads.value(ctx.commandBuffer, ctx.caster, stat, Float.NaN);
        if (Float.isNaN(current)
            || (atLeast != null && current < ctx.scaled(atLeast)) || (below != null && current >= ctx.scaled(below)))
            ctx.fail(FailReason.GUARD, "Stat");
    }

    static
    {
        CODEC = BuilderCodec.builder(StatGuard.class, StatGuard::new)
                .append(new KeyedCodec<>("Stat", com.hypixel.hytale.codec.Codec.STRING, true), (c, v) -> c.statId = v, c -> c.statId).add()
                .append(new KeyedCodec<>("AtLeast", ScaledFloat.CODEC), (c, v) -> c.atLeast = v, c -> c.atLeast).add()
                .append(new KeyedCodec<>("Below", ScaledFloat.CODEC), (c, v) -> c.below = v, c -> c.below).add()
                .build();
    }
}
