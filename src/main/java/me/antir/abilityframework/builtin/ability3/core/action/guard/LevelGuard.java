package me.antir.abilityframework.builtin.ability3.core.action.guard;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.data.FailReason;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Guards on the running cast's level: {"Type": "Level", "AtLeast": 5}. Level-gated branches
 * hang off this — an ability that only unlocks its extra waves at level 5 and full waves
 * at 10: {"Type": "If", "If": {"Type": "Level", "AtLeast": 10}, "Then": [...], "Else": [...]}.
 */
public class LevelGuard implements Action
{
    public static final BuilderCodec<LevelGuard> CODEC = BuilderCodec.builder(LevelGuard.class, LevelGuard::new)
        .append(new KeyedCodec<>("AtLeast", ScaledFloat.CODEC), (c, v) -> c.atLeast = v, c -> c.atLeast).add()
        .append(new KeyedCodec<>("AtMost", ScaledFloat.CODEC), (c, v) -> c.atMost = v, c -> c.atMost).add()
        .build();

    private ScaledFloat atLeast;
    private ScaledFloat atMost;

    @Override
    public boolean sideEffectFree() {
        return true;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (atLeast == null && atMost == null) ctx.error("Level guard needs \"AtLeast\" and/or \"AtMost\"");
        if (atLeast != null) atLeast.resolve(ctx, "AtLeast");
        if (atMost != null) atMost.resolve(ctx, "AtMost");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        int level = ctx.level;
        if ((atLeast != null && level < (int) Math.round(atLeast.value(ctx)))
            || (atMost != null && level > (int) Math.round(atMost.value(ctx))))
            ctx.fail(FailReason.GUARD, "Level");
    }
}
