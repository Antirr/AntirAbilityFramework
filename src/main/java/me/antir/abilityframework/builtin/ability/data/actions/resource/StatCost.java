package me.antir.abilityframework.builtin.ability.data.actions.resource;

import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.util.EntityStatsUtil;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Spends an engine entity stat.
 *
 * <pre>
 * "Resources": { "Stat": { "Stat": "CursedEnergy", "Amount": "@CastCost" } }
 * "Resources": { "Stat": [ { "Stat": "Stamina", "Amount": 12 },
 *                          { "Stat": "Health",  "Amount": "0.05 * Stat.Max.Health" } ] }
 * </pre>
 *
 * Note that some base-game stats have a zero-width range ({@code Mana} is {@code Max: 0}); a cost
 * billed to one can never be paid.
 */
public final class StatCost implements ICost
{
    /**
     * Floor for a non-zero cost after modifiers, since compounding discounts can otherwise reach a
     * price that reads as free. A constant, not an authored field.
     */
    public static final float MIN_COST = 1.0f;

    private final int statIndex;
    private final String statName;
    private final Value amount;

    public StatCost(int statIndex, String statName, Value amount)
    {
        this.statIndex = statIndex;
        this.statName = statName;
        this.amount = amount;
    }

    /** {@code "Stat": { "Stat": "CursedEnergy", "Amount": "@CastCost" }} inside a {@code Resources} block. */
    @Nullable
    public static StatCost compile(@Nullable BsonValue body, AbilityCompile out, boolean abilityScoped)
    {
        BsonDocument config = Bson.asDoc(body);
        String name = Bson.str(config, "Stat", "");
        if (name == null || name.isEmpty())
        {
            out.error("Stat", "a stat cost names the stat it spends");
            return null;
        }

        int index = EntityStatType.getAssetMap() == null ? Integer.MIN_VALUE : EntityStatsUtil.getStatIndex(name);
        if (index == Integer.MIN_VALUE)
        {
            out.error("Stat", "'" + name + "' is not an entity stat");
            return null;
        }
        // Tagged with the resource, since every stat cost shares the field name "Cost.Stat.Amount".
        return new StatCost(index, name,
            out.value(Bson.get(config, "Amount"), "Cost.Stat.Amount", 0.0f, TAG_COST, name));
    }

    @Override
    public float amount(AbilityContext ctx) {
        return floor(this.amount.get(ctx));
    }

    /** Floored at {@link #MIN_COST} only when positive; zero stays free. */
    static float floor(float value)
    {
        if (value <= 0.0f) return 0.0f;
        return value < MIN_COST ? MIN_COST : value;
    }

    @Override
    public boolean check(AbilityContext ctx)
    {
        float cost = amount(ctx);
        if (cost <= 0.0f) return true;

        EntityStatValue value = EntityStatsUtil.getStatFor(ctx.getCasterRef(), ctx.getStore(), this.statIndex);
        return value != null && value.get() >= cost;
    }

    @Override
    public void pay(AbilityContext ctx)
    {
        float cost = amount(ctx);
        if (cost <= 0.0f) return;

        EntityStatMap stats = ctx.getComponent(ctx.getCasterRef(), EntityStatMap.getComponentType());
        if (stats != null) stats.subtractStatValue(this.statIndex, cost);
    }

    @Override
    public String describe() {
        return this.statName;
    }

    @Override
    public String resource() {
        return this.statName;
    }
}
