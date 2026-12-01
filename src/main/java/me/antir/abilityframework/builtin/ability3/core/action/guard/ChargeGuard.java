package me.antir.abilityframework.builtin.ability3.core.action.guard;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.data.FailReason;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Guards on the cast's hold-charge fraction (clamp(held / MaxSeconds); 1 when the ability
 * has no charge window): {"Type": "Charge", "AtLeast": 0.8}. Discrete tiers off one analog
 * hold — full-charge plays the big animation, partial the small one:
 * {"Type": "If", "If": {"Type": "Charge", "AtLeast": 0.8}, "Then": [...], "Else": [...]}.
 */
public class ChargeGuard implements Action
{
    public static final BuilderCodec<ChargeGuard> CODEC = BuilderCodec.builder(ChargeGuard.class, ChargeGuard::new)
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
        if (atLeast == null && atMost == null) ctx.error("Charge guard needs \"AtLeast\" and/or \"AtMost\"");
        if (atLeast != null) atLeast.resolve(ctx, "AtLeast");
        if (atMost != null) atMost.resolve(ctx, "AtMost");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        float value = ctx.chargeFraction;
        if ((atLeast != null && value < ctx.scaled(atLeast)) || (atMost != null && value > ctx.scaled(atMost)))
            ctx.fail(FailReason.GUARD, "Charge");
    }
}
