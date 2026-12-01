package me.antir.abilityframework.builtin.ability3.data.cost;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.calc.CalculatorRef;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Spends an engine entity stat: {"Type": "Stat", "Stat": "Stamina", "Amount": [20, 25, 30]}.
 * New class resources should be new EntityStatType assets, not a parallel system
 * (design doc 4.4).
 *
 * <p>An optional {@code "Modifier"} calculator scales the amount at evaluation time
 * (e.g. a stat-driven cost reduction); the effective amount is what affordability
 * checks, spending, and UI previews all use.
 */
public class StatCost implements IAbilityCost
{
    public static final BuilderCodec<StatCost> CODEC = BuilderCodec.builder(StatCost.class, StatCost::new)
        .append(new KeyedCodec<>("Stat", com.hypixel.hytale.codec.Codec.STRING, true), (c, v) -> c.statId = v, c -> c.statId)
        .add()
        .append(new KeyedCodec<>("Amount", ScaledFloat.CODEC, true), (c, v) -> c.amount = v, c -> c.amount)
        .add()
        .append(new KeyedCodec<>("Modifier", CalculatorRef.CODEC), (c, v) -> c.modifier = v, c -> c.modifier)
        .documentation("Optional runtime multiplier on Amount: a named calculator or an inline {\"Type\": ...} object.")
        .add()
        .build();

    // The authored id (JSON or code); interned to the index in link.
    private String statId;
    private int stat = Integer.MIN_VALUE;
    private ScaledFloat amount = ScaledFloat.of(0.0f);
    private CalculatorRef modifier;

    public StatCost() {
    }

    public StatCost(String statName, ScaledFloat amount)
    {
        this.statId = statName;
        this.amount = amount;
    }

    /** Sets the named damage/cost calculator modifier (JSON "Modifier": "ArcaneCost"). */
    public StatCost modifier(String name) { this.modifier = CalculatorRef.named(name); return this; }

    /** The stat this cost spends (UI needs the stat identity next to the amount). */
    public EntityStatType statType() {
        return stat != Integer.MIN_VALUE ? EntityStatType.getAssetMap().getAsset(stat) : null;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (statId == null) {
            ctx.error("Stat cost is missing its \"Stat\"");
            return;
        }
        stat = ctx.assetIndex(EntityStatType.getAssetMap(), "entity stat", "Stat", statId);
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
        EntityStatMap statMap = ctx.commandBuffer.getComponent(ctx.caster, EntityStatMap.getComponentType());
        if (statMap == null) return false;
        EntityStatValue value = statMap.get(stat);
        return value != null && value.get() >= effectiveAmount(ctx);
    }

    @Override
    public void spend(AbilityContext ctx)
    {
        EntityStatMap statMap = ctx.commandBuffer.getComponent(ctx.caster, EntityStatMap.getComponentType());
        if (statMap != null) statMap.subtractStatValue(stat, effectiveAmount(ctx));
    }
}
