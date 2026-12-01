package me.antir.abilityframework.builtin.ability3.data.calc;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Combines child calculators: {@code {"Type": "Sum", "Of": [...]}} or
 * {@code {"Type": "Product", "Of": [...]}}. Children may be inline objects or named
 * references, mixed freely.
 */
public class CompositeCalculator implements Calculator
{
    private enum Op { Sum, Product }

    private static BuilderCodec<CompositeCalculator> codec(Op op)
    {
        return BuilderCodec.builder(CompositeCalculator.class, () -> new CompositeCalculator(op))
            .append(new KeyedCodec<>("Of", new ArrayCodec<>(CalculatorRef.CODEC, CalculatorRef[]::new), true), (c, v) -> c.of = v, c -> c.of).add()
            .build();
    }

    public static final BuilderCodec<CompositeCalculator> SUM_CODEC = codec(Op.Sum);
    public static final BuilderCodec<CompositeCalculator> PRODUCT_CODEC = codec(Op.Product);

    private final Op op;
    private CalculatorRef[] of = new CalculatorRef[0];

    private CompositeCalculator(Op op)
    {
        this.op = op;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (of.length == 0)
        {
            ctx.error(op + " calculator needs a non-empty \"Of\" list");
            return;
        }
        for (int i = 0; i < of.length; i++)
            of[i].resolve(ctx, "Of[" + i + "]");
    }

    @Override
    public float compute(AbilityContext ctx, Ref<EntityStore> target)
    {
        float result = op == Op.Sum ? 0.0f : 1.0f;
        for (CalculatorRef ref : of)
        {
            float v = ref.compute(ctx, target);
            result = op == Op.Sum ? result + v : result * v;
        }
        return result;
    }
}
