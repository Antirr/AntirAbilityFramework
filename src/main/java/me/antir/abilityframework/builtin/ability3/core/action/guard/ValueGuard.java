package me.antir.abilityframework.builtin.ability3.core.action.guard;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.FailReason;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Numeric gate over any {@link ScaledFloat}: aborts when the evaluated value falls outside
 * the bounds. {@code {"Type": "Value", "Value": "@Electric", "AtLeast": 1}} — the
 * param-space sibling of {@code FetchValue} (which reads AbilityData): this is how content
 * branches on a {@code @Param} a talent/modifier flipped, a charge fraction, or any
 * expression, without touching a data store.
 *
 * <p>{@code Below} is the exclusive upper bound (mirrors FetchValue/Stat). With no bounds
 * authored the guard defaults to {@code AtLeast: 1} (the "is this switch on" read).
 */
public class ValueGuard implements Action
{
    public static final BuilderCodec<ValueGuard> CODEC;

    private ScaledFloat value;
    private ScaledFloat atLeast;
    private ScaledFloat below;

    public ValueGuard() {}

    public ValueGuard(ScaledFloat value, ScaledFloat atLeast)
    {
        this.value = value;
        this.atLeast = atLeast;
    }

    @Override
    public boolean sideEffectFree() {
        return true;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (value == null) ctx.error("Value guard is missing its \"Value\"");
        else value.resolve(ctx, "Value");
        if (atLeast == null && below == null) atLeast = ScaledFloat.of(1.0f);
        if (atLeast != null) atLeast.resolve(ctx, "AtLeast");
        if (below != null) below.resolve(ctx, "Below");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (value == null) return;
        float evaluated = ctx.scaled(value);
        if ((atLeast != null && evaluated < ctx.scaled(atLeast))
            || (below != null && evaluated >= ctx.scaled(below)))
            ctx.fail(FailReason.GUARD, "Value");
    }

    static
    {
        CODEC = BuilderCodec.builder(ValueGuard.class, ValueGuard::new)
                .append(new KeyedCodec<>("Value", ScaledFloat.CODEC, true), (g, v) -> g.value = v, g -> g.value)
                .documentation("The number to test — a constant, @Param, or expression/calculator.").add()
                .append(new KeyedCodec<>("AtLeast", ScaledFloat.CODEC), (g, v) -> g.atLeast = v, g -> g.atLeast)
                .documentation("Inclusive lower bound; defaults to 1 when no bound is authored.").add()
                .append(new KeyedCodec<>("Below", ScaledFloat.CODEC), (g, v) -> g.below = v, g -> g.below)
                .documentation("Exclusive upper bound: the value must be strictly less than this.").add()
                .build();
    }
}
