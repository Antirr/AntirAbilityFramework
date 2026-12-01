package me.antir.abilityframework.builtin.ability3.data.calc;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * A level-scaled constant: {@code {"Type": "Constant", "Value": [1.0, 1.1, 1.2]}}.
 * Bridges baked {@link ScaledFloat} values into calculator composites (Sum/Product).
 */
public class ConstantCalculator implements Calculator
{
    public static final BuilderCodec<ConstantCalculator> CODEC = BuilderCodec.builder(ConstantCalculator.class, ConstantCalculator::new)
        .append(new KeyedCodec<>("Value", ScaledFloat.CODEC, true), (c, v) -> c.value = v, c -> c.value).add()
        .build();

    private ScaledFloat value = ScaledFloat.of(1.0f);

    @Override
    public void link(LinkContext ctx)
    {
        value.resolve(ctx, "Value");
    }

    @Override
    public float compute(AbilityContext ctx, Ref<EntityStore> target) {
        return ctx.scaled(value);
    }
}
