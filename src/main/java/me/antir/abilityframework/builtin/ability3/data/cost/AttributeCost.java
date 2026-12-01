package me.antir.abilityframework.builtin.ability3.data.cost;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.calc.CalculatorRef;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.attributes.api.AttributeService;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;
import me.antir.abilityframework.builtin.attributes.data.clamp.RangeBound;

/**
 * Spends a pool-style {@link EntityAttributeType} attribute (e.g. {@code Output}):
 * {@code {"Type": "Attribute", "Attribute": "Output", "Amount": 30}}. Same optional
 * {@code "Modifier"} calculator and global {@link CostMultipliers} treatment as StatCost.
 *
 * <p>Affordability reads the EFFECTIVE value (what the player sees — an active overcharge
 * override counts as spendable); spending subtracts from the BASE via
 * {@link AttributeService#setBase}, clamped to the attribute's {@link RangeBound}, so the
 * per-tick change event and network update ride along. While a VALUE override is active the
 * displayed value won't move until the override clears — the base drain still lands.
 */
public class AttributeCost implements IAbilityCost
{
    public static final BuilderCodec<AttributeCost> CODEC = BuilderCodec.builder(AttributeCost.class, AttributeCost::new)
        .append(new KeyedCodec<>("Attribute", Codec.STRING, true), (c, v) -> c.attributeId = v, c -> c.attributeId).add()
        .append(new KeyedCodec<>("Amount", ScaledFloat.CODEC, true), (c, v) -> c.amount = v, c -> c.amount).add()
        .append(new KeyedCodec<>("Modifier", CalculatorRef.CODEC), (c, v) -> c.modifier = v, c -> c.modifier)
        .documentation("Optional runtime multiplier on Amount: a named calculator or an inline {\"Type\": ...} object.").add()
        .build();

    private String attributeId;
    private transient int attribute = Integer.MIN_VALUE;
    private ScaledFloat amount = ScaledFloat.of(0.0f);
    private CalculatorRef modifier;

    public AttributeCost() {}

    public AttributeCost(String attributeId, ScaledFloat amount)
    {
        this.attributeId = attributeId;
        this.amount = amount;
    }

    /** Sets the named cost calculator modifier (JSON "Modifier": "ArcaneCost"). */
    public AttributeCost modifier(String name) { this.modifier = CalculatorRef.named(name); return this; }

    /** The attribute this cost spends (UI needs the identity next to the amount). */
    public String attributeName() {
        return attributeId != null ? attributeId : "";
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (attributeId == null || attributeId.isEmpty())
        {
            ctx.error("Attribute cost is missing its \"Attribute\"");
            return;
        }
        attribute = EntityAttributeType.getIndex(attributeId);
        if (attribute < 0) ctx.error("Attribute cost references unknown attribute \"" + attributeId + "\"");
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
        if (attribute < 0 || ctx.caster == null || !ctx.caster.isValid()) return false;
        return AttributeService.getValue(ctx.caster, ctx.commandBuffer, attribute) >= effectiveAmount(ctx);
    }

    @Override
    public void spend(AbilityContext ctx)
    {
        if (attribute < 0 || ctx.caster == null || !ctx.caster.isValid()) return;
        double target = AttributeService.getBase(ctx.caster, ctx.commandBuffer, attribute) - effectiveAmount(ctx);
        RangeBound rb = AttributeService.getBound(ctx.caster, ctx.commandBuffer, attribute, RangeBound.class);
        if (rb != null) target = Math.max(rb.getMin(), Math.min(rb.getMax(), target));
        AttributeService.setBase(ctx.caster, ctx.commandBuffer, attribute, target);
    }
}
