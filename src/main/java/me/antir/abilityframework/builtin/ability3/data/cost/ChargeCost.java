package me.antir.abilityframework.builtin.ability3.data.cost;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Spends cooldown charges of the RUNNING ability beyond the one the activation already took:
 * {@code {"Type": "Charge", "Amount": 2}} — an empowered variant that burns extra charges from
 * the same auto-regen pool. Affordability runs the lazy refill bookkeeping first so the count
 * is live (same as the {@code Charges} action); spending calls {@code consumeCharge} per
 * charge, so each burns a full refill period. Amount defaults to 1; no cost multipliers —
 * charges are discrete.
 */
public class ChargeCost implements IAbilityCost
{
    public static final BuilderCodec<ChargeCost> CODEC = BuilderCodec.builder(ChargeCost.class, ChargeCost::new)
        .append(new KeyedCodec<>("Amount", ScaledFloat.CODEC), (c, v) -> c.amount = v != null ? v : ScaledFloat.of(1.0f), c -> c.amount)
        .documentation("Charges to spend (default 1).").add()
        .build();

    private ScaledFloat amount = ScaledFloat.of(1.0f);

    public ChargeCost() {}

    public ChargeCost(ScaledFloat amount) {
        this.amount = amount;
    }

    @Override
    public void link(LinkContext ctx)
    {
        amount.resolve(ctx, "Amount");
        amount.validateRange(ctx, "Amount", 0.0f, Float.MAX_VALUE);
    }

    @Override
    public float effectiveAmount(AbilityContext ctx) {
        return Math.max(0, Math.round(ctx.scaled(amount)));
    }

    @Override
    public boolean canAfford(AbilityContext ctx)
    {
        if (ctx.program == null) return false;
        String abilityId = ctx.program.id;
        int level = Math.min(ctx.level, ctx.program.maxLevel);
        long cooldownTicks = ctx.secondsToTicks(ctx.program.cooldownSeconds.get(level));
        AbilityBooks.refillCharges(ctx.commandBuffer, ctx.caster, abilityId, ctx.tick(), cooldownTicks, ctx.tps());
        int remaining = AbilityProgram.chargesAt(ctx.program.maxChargesScaled, ctx.program.maxCharges, level)
            - AbilityBooks.chargesUsed(ctx.commandBuffer, ctx.caster, abilityId);
        return remaining >= (int) effectiveAmount(ctx);
    }

    @Override
    public void spend(AbilityContext ctx)
    {
        if (ctx.program == null) return;
        String abilityId = ctx.program.id;
        int level = Math.min(ctx.level, ctx.program.maxLevel);
        long cooldownTicks = ctx.secondsToTicks(ctx.program.cooldownSeconds.get(level));
        int count = (int) effectiveAmount(ctx);
        for (int i = 0; i < count; i++)
            AbilityBooks.consumeCharge(ctx.commandBuffer, ctx.caster, abilityId, ctx.tick(), cooldownTicks, ctx.tps(), 0);
    }
}
