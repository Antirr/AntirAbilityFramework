package me.antir.abilityframework.builtin.ability3.core.action.guard;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.data.FailReason;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Guards on the cast's stepped charge LEVEL — completed Chargeable Thresholds steps (0 when
 * not charged past the first step, or the ability has no steps): {"Type": "ChargeLevel",
 * "AtLeast": 2}. The discrete sibling of {@link ChargeGuard} (which tests the 0..1
 * sub-fraction of the current step).
 *
 * <p>{@code UnlessLevel} makes the charge requirement level-gated: when the caster's ability
 * level is at least {@code UnlessLevel}, the guard PASSES unconditionally — the mastery
 * bypass. In the GATE this lets a high enough caster fire a move at zero charge (a tap)
 * while a lower one must still charge past the first step: {"Type": "ChargeLevel",
 * "AtLeast": 1, "UnlessLevel": 5}.
 */
public class ChargeLevelGuard implements Action
{
    public static final BuilderCodec<ChargeLevelGuard> CODEC = BuilderCodec.builder(ChargeLevelGuard.class, ChargeLevelGuard::new)
        .append(new KeyedCodec<>("AtLeast", ScaledFloat.CODEC), (c, v) -> c.atLeast = v, c -> c.atLeast).add()
        .append(new KeyedCodec<>("AtMost", ScaledFloat.CODEC), (c, v) -> c.atMost = v, c -> c.atMost).add()
        .append(new KeyedCodec<>("UnlessLevel", ScaledFloat.CODEC), (c, v) -> c.unlessLevel = v, c -> c.unlessLevel)
        .documentation("Caster level at/above which the charge requirement is waived and the guard always passes "
                + "(the mastery bypass — e.g. a level-5 zero-charge tap).").add()
        .build();

    private ScaledFloat atLeast;
    private ScaledFloat atMost;
    private ScaledFloat unlessLevel;

    public ChargeLevelGuard() {}

    /** Code-authoring: {@code new ChargeLevelGuard(1)} = at least 1 completed step. */
    public ChargeLevelGuard(int atLeast) { this.atLeast = ScaledFloat.of(atLeast); }

    @Override
    public boolean sideEffectFree() {
        return true;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (atLeast == null && atMost == null) ctx.error("ChargeLevel guard needs \"AtLeast\" and/or \"AtMost\"");
        if (atLeast != null) atLeast.resolve(ctx, "AtLeast");
        if (atMost != null) atMost.resolve(ctx, "AtMost");
        if (unlessLevel != null) unlessLevel.resolve(ctx, "UnlessLevel");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (unlessLevel != null && ctx.level >= (int) Math.round(unlessLevel.value(ctx))) return; // mastery bypass — requirement waived
        int value = ctx.chargeLevel;
        if ((atLeast != null && value < (int) Math.round(atLeast.value(ctx)))
            || (atMost != null && value > (int) Math.round(atMost.value(ctx))))
            ctx.fail(FailReason.GUARD, "ChargeLevel");
    }
}
