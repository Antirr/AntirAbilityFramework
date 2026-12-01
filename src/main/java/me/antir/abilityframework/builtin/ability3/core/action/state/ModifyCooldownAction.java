package me.antir.abilityframework.builtin.ability3.core.action.state;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;

/**
 * Shifts cooldown refill timers on the caster's ability components — the Reverse Cursed
 * Technique "Techniques" task: <pre>{"Type": "ModifyCooldown", "Seconds": -0.8}</pre>
 * Negative seconds recover cooldowns faster. Targets one ability by id, or (default)
 * every slot except the one currently running.
 *
 * <p><b>{@code Seconds} is a RATE — seconds of cooldown removed per second of channel</b>, scaled
 * by the length of the pulse running it. Authored per-pulse instead, the number silently means a
 * different thing at every {@code IntervalSeconds}, and the only way to make the bar move smoothly
 * (a shorter interval) is also the thing that multiplies the effect. As a rate, the interval
 * becomes what it should be — a pure smoothness knob that changes how the reduction LOOKS and
 * nothing about how strong it is.
 *
 * <p>The sub-tick remainder is CARRIED rather than rounded away. At a tenth-second pulse a shift
 * lands somewhere around two-and-a-half ticks, and dropping the half every time is a permanent
 * shortfall of a fifth or more — the finer the interval, the worse the leak, which would punish
 * exactly the setting that makes it look best.
 */
public class ModifyCooldownAction implements Action
{
    public static final BuilderCodec<ModifyCooldownAction> CODEC = BuilderCodec.builder(ModifyCooldownAction.class, ModifyCooldownAction::new)
        .append(new KeyedCodec<>("Ability", Codec.STRING), (a, v) -> a.ability = v, a -> a.ability)
        .documentation("Ability id to adjust; omit for all slots except the running one.").add()
        .append(new KeyedCodec<>("Seconds", ScaledFloat.CODEC), (a, v) -> a.seconds = v, a -> a.seconds)
        .documentation("Seconds of cooldown shifted PER SECOND of channel; negative recovers sooner. "
                + "Outside a channel one execution counts as one game tick.").add()
        .append(new KeyedCodec<>("Charges", ScaledFloat.CODEC), (a, v) -> a.charges = v, a -> a.charges)
        .documentation("Spent CHARGES handed back, negative = refunded (same sign convention as Seconds: below "
                + "zero helps the caster). Whole charges only, accumulated across pulses like the sub-tick "
                + "remainder — so \"-0.25\" is one charge back per four seconds of channel. The recovery timer is "
                + "left running, so a refund never sets back a charge that was nearly ready anyway.").add()
        .build();

    /** Where the sub-tick remainder waits for the next pulse. Shared: one shift is in flight at a time. */
    private static final int CARRY_KEY = DataKeys.intern("CooldownShiftCarry");
    /** The same, for the fractional part of a charge refund. */
    private static final int CHARGE_CARRY_KEY = DataKeys.intern("CooldownChargeCarry");

    private String ability = "";
    private ScaledFloat seconds;
    private ScaledFloat charges;

    @Override
    public void link(LinkContext ctx)
    {
        if (seconds == null && charges == null) ctx.error("ModifyCooldown needs a \"Seconds\" or a \"Charges\"");
        if (seconds != null) seconds.resolve(ctx, "Seconds");
        if (charges != null) charges.resolve(ctx, "Charges");
    }

    @Override
    public void execute(AbilityContext ctx)
    {



        // Both are rates, both bank their remainder, and both are resolved BEFORE the slot walk so a
        // fraction is banked once rather than once per slot.
        long deltaTicks = seconds != null
            ? carry(ctx, CARRY_KEY, (double) ctx.scaled(seconds) * ctx.pulseSeconds() * ctx.tps())
            : 0L;
        long refund = charges != null
            ? -carry(ctx, CHARGE_CARRY_KEY, (double) ctx.scaled(charges) * ctx.pulseSeconds())
            : 0L;
        if (deltaTicks == 0L && refund <= 0L) return;

        if (ability != null && !ability.isEmpty())
        {
            if (AbilityBooks.knows(ctx.commandBuffer, ctx.caster, ability))
                adjust(ctx, ability, deltaTicks, refund);
            return;
        }
        int count = AbilityBooks.slotCount(ctx.commandBuffer, ctx.caster);
        for (int slot = 0; slot < count; slot++)
        {
            if (slot == ctx.slot) continue;
            String id = AbilityBooks.abilityId(ctx.commandBuffer, ctx.caster, slot);
            if (id != null) adjust(ctx, id, deltaTicks, refund);
        }
    }

    /**
     * Shifts BOTH pools of a slot. A multi-move kit keeps its move timers in a pool of their own,
     * entirely separate from the ability-level one — so touching only the latter left every
     * per-move cooldown (Pull_Orb's Summon, a tool moveset's swings) completely unaffected,
     * which is most of what a player actually watches recover.
     */
    private static void adjust(AbilityContext ctx, String abilityId, long deltaTicks, long refund)
    {
        if (deltaTicks != 0L)
        {
            AbilityBooks.adjustChargeTimer(ctx.commandBuffer, ctx.caster, abilityId, deltaTicks, ctx.tps());
            AbilityBooks.adjustMoveChargeTimers(ctx.commandBuffer, ctx.caster, abilityId, deltaTicks);
        }
        if (refund > 0L)
        {
            int give = (int) Math.min(Integer.MAX_VALUE, refund);
            AbilityBooks.refundCharges(ctx.commandBuffer, ctx.caster, abilityId, give);
            AbilityBooks.refundMoveCharges(ctx.commandBuffer, ctx.caster, abilityId, give);
        }
    }

    /**
     * Banks {@code exactTicks} and hands back the whole ticks now owed, keeping the fraction for
     * next time. Truncation is toward zero on both signs, so the carry always holds the part that
     * has not been spent and a reduction never overshoots into the future.
     */
    private static long carry(AbilityContext ctx, int key, double exact)
    {
        AbilityData data = ctx.ensureComponent(ctx.caster, AbilityData.getComponentType());
        if (data == null) return Math.round(exact); // no store to bank in — round and accept the drift

        double banked = data.getNumber(key, 0.0) + exact;
        long whole = (long) banked;
        data.setNumber(key, banked - whole);
        return whole;
    }
}
