package me.antir.abilityframework.builtin.ability3.core.action.guard;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.FailReason;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Probabilistic gate: aborts the cast with probability {@code 1 - Chance}.
 * {@code {"Type": "Chance", "Chance": 0.25}} succeeds ~25% of the time.
 *
 * <p>{@code Chance} is a 0..1 probability (a {@link ScaledFloat}, so it can be
 * {@code @Param}/expr-driven — e.g. a stat-fed proc rate). Values are clamped to
 * [0, 1]; the roll uses {@code ctx.rng}, so it is deterministic per cast/tick seed.
 */
public class ChanceGuard implements Action
{
    public static final BuilderCodec<ChanceGuard> CODEC;

    private ScaledFloat chance;

    public ChanceGuard() {}

    public ChanceGuard(ScaledFloat chance)
    {
        this.chance = chance;
    }

    @Override
    public boolean sideEffectFree() {
        return true;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (chance == null) ctx.error("Chance guard is missing its \"Chance\"");
        else chance.resolve(ctx, "Chance");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        float p = ctx.scaled(chance);
        if (p <= 0.0f || ctx.rng.nextFloat() >= p) ctx.fail(FailReason.GUARD, "Chance");
    }

    static
    {
        CODEC = BuilderCodec.builder(ChanceGuard.class, ChanceGuard::new)
                .append(new KeyedCodec<>("Chance", ScaledFloat.CODEC), (c, v) -> c.chance = v, c -> c.chance).add()
                .build();
    }
}
