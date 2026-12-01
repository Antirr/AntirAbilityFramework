package me.antir.abilityframework.builtin.ability3.data.calc;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Clamps an inner calculator into [Min, Max]:
 * {@code {"Type": "Clamp", "Min": 0.5, "Max": 2.0, "Of": {"Type": "Stat", ...}}}.
 * The standard guard rail around open-ended stat scaling.
 */
public class ClampCalculator implements Calculator
{
    public static final BuilderCodec<ClampCalculator> CODEC = BuilderCodec.builder(ClampCalculator.class, ClampCalculator::new)
        .append(new KeyedCodec<>("Of", CalculatorRef.CODEC, true), (c, v) -> c.of = v, c -> c.of).add()
        .append(new KeyedCodec<>("Min", ScaledFloat.CODEC), (c, v) -> c.min = v, c -> c.min).add()
        .append(new KeyedCodec<>("Max", ScaledFloat.CODEC), (c, v) -> c.max = v, c -> c.max).add()
        .build();

    private CalculatorRef of;
    private ScaledFloat min = ScaledFloat.of(-Float.MAX_VALUE);
    private ScaledFloat max = ScaledFloat.of(Float.MAX_VALUE);

    @Override
    public void link(LinkContext ctx)
    {
        if (of == null)
        {
            ctx.error("Clamp calculator is missing its \"Of\"");
            return;
        }
        of.resolve(ctx, "Of");
        min.resolve(ctx, "Min");
        max.resolve(ctx, "Max");
    }

    @Override
    public float compute(AbilityContext ctx, Ref<EntityStore> target)
    {
        float lo = ctx.scaled(min);
        float hi = ctx.scaled(max);
        return Math.max(lo, Math.min(hi, of.compute(ctx, target)));
    }
}
