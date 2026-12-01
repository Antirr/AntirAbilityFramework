package me.antir.abilityframework.builtin.ability3.core.action.state;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.FailReason;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;

/**
 * Self-guarding check of the caster's remaining cooldown charges for the RUNNING ability:
 * {"Type": "Charges", "AtLeast": 2} aborts the cast when out of range. NOT a pure guard —
 * it runs the refill bookkeeping so the count is live — so it belongs AFTER the commit
 * marker (never probed by If/Not/AI). Inside Execute the activation has already spent its
 * charge: with Cooldown.Charges = 3, the first cast from full sees 2 remaining. Per-count
 * animation/VFX branches wrap it in Optional instead of If.
 */
public class ChargesAction implements Action
{
    public static final BuilderCodec<ChargesAction> CODEC = BuilderCodec.builder(ChargesAction.class, ChargesAction::new)
        .append(new KeyedCodec<>("AtLeast", ScaledFloat.CODEC), (c, v) -> c.atLeast = v, c -> c.atLeast).add()
        .append(new KeyedCodec<>("AtMost", ScaledFloat.CODEC), (c, v) -> c.atMost = v, c -> c.atMost).add()
        .build();

    private ScaledFloat atLeast;
    private ScaledFloat atMost;

    @Override
    public void link(LinkContext ctx)
    {
        if (atLeast == null && atMost == null) ctx.error("Charges action needs \"AtLeast\" and/or \"AtMost\"");
        if (atLeast != null) atLeast.resolve(ctx, "AtLeast");
        if (atMost != null) atMost.resolve(ctx, "AtMost");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.program == null)
        {
            ctx.fail(FailReason.CHARGES, "Charges");
            return;
        }

        // The pool is keyed by ability id now, so there is no slot to resolve — a forced cast of
        // something unlearned reads the resting "nothing spent" and passes on its own.
        String abilityId = ctx.program.id;
        int level = Math.min(ctx.level, ctx.program.maxLevel);
        int cooldownTicks = ctx.secondsToTicks(ctx.program.cooldownSeconds.get(level));
        AbilityBooks.refillCharges(ctx.commandBuffer, ctx.caster, abilityId, ctx.tick(), cooldownTicks, ctx.tps());
        int remaining = AbilityProgram.chargesAt(ctx.program.maxChargesScaled, ctx.program.maxCharges, level)
            - AbilityBooks.chargesUsed(ctx.commandBuffer, ctx.caster, abilityId);
        if ((atLeast != null && remaining < (int) Math.round(atLeast.value(ctx)))
            || (atMost != null && remaining > (int) Math.round(atMost.value(ctx))))
            ctx.fail(FailReason.CHARGES, "Charges");
    }
}
