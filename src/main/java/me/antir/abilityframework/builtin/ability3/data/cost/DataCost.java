package me.antir.abilityframework.builtin.ability3.data.cost;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.calc.CalculatorRef;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Spends an {@link AbilityData} number on the caster (the unified cost, replacing the old Var cost):
 * {@code {"Type": "Data", "Key": "Heat", "Amount": 25}}. Supports the same optional {@code "Modifier"}
 * calculator as StatCost; the effective amount is what affordability, spending, and UI previews use.
 */
public class DataCost implements IAbilityCost
{
    public static final BuilderCodec<DataCost> CODEC = BuilderCodec.builder(DataCost.class, DataCost::new)
        .append(new KeyedCodec<>("Key", Codec.STRING, true), (c, v) -> c.key = v, c -> c.key).add()
        .append(new KeyedCodec<>("Amount", ScaledFloat.CODEC, true), (c, v) -> c.amount = v, c -> c.amount).add()
        .append(new KeyedCodec<>("Modifier", CalculatorRef.CODEC), (c, v) -> c.modifier = v, c -> c.modifier)
        .documentation("Optional runtime multiplier on Amount: a named calculator or an inline {\"Type\": ...} object.").add()
        .build();

    private String key = "";
    private transient int keyIndex;
    private ScaledFloat amount = ScaledFloat.of(0.0f);
    private CalculatorRef modifier;

    /** The data key this cost spends (UI needs the identity next to the amount). */
    public String keyName() {
        return key;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (key.isEmpty()) ctx.error("Data cost is missing its \"Key\"");
        else keyIndex = DataKeys.intern(key);
        amount.resolve(ctx, "Amount");
        amount.validateRange(ctx, "Amount", 0.0f, Float.MAX_VALUE);
        if (modifier != null) modifier.resolve(ctx, "Modifier");
    }

    @Override
    public float effectiveAmount(AbilityContext ctx)
    {
        float value = ctx.scaled(amount);
        if (modifier != null) value *= modifier.compute(ctx, null);
        return Math.max(0.0f, value * CostMultipliers.resolve(ctx));
    }

    @Override
    public boolean canAfford(AbilityContext ctx)
    {
        AbilityData store = ctx.commandBuffer.getComponent(ctx.caster, AbilityData.getComponentType());
        double value = store != null ? store.getNumber(keyIndex, 0.0) : 0.0;
        return value >= effectiveAmount(ctx);
    }

    @Override
    public void spend(AbilityContext ctx)
    {
        ctx.ensureComponent(ctx.caster, AbilityData.getComponentType()).addNumber(keyIndex, -effectiveAmount(ctx));
    }
}
