package me.antir.abilityframework.builtin.ability.data.actions.resource;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.builtin.attributes.api.AttributeService;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Spends an attribute's current value: the {@link StatCost} twin for the Attributes sub-plugin's
 * store.
 *
 * <pre>
 * "Resources": { "Attribute": { "Attribute": "CursedEnergy", "Amount": "@CastCost" } }
 * </pre>
 */
public final class AttributeCost implements ICost
{
    private final int typeIndex;
    private final String typeName;
    private final Value amount;

    public AttributeCost(int typeIndex, String typeName, Value amount)
    {
        this.typeIndex = typeIndex;
        this.typeName = typeName;
        this.amount = amount;
    }

    /** {@code "Attribute": { "Attribute": "CursedEnergy", "Amount": "@CastCost" }}. */
    @Nullable
    public static AttributeCost compile(@Nullable BsonValue body, AbilityCompile out, boolean abilityScoped)
    {
        BsonDocument config = Bson.asDoc(body);
        String name = Bson.str(config, "Attribute", "");
        if (name == null || name.isEmpty())
        {
            out.error("Attribute", "an attribute cost names the attribute it spends");
            return null;
        }

        // Absent when the Attributes sub-plugin is disabled; its asset map would throw.
        if (EntityAttributeType.getAssetStore() == null)
        {
            out.error("Attribute", "the Attributes sub-plugin is not loaded, so '" + name + "' cannot be spent");
            return null;
        }
        int index = EntityAttributeType.getIndex(name);
        if (index < 0)
        {
            out.error("Attribute", "'" + name + "' is not an attribute");
            return null;
        }
        return new AttributeCost(index, name,
            out.value(Bson.get(config, "Amount"), "Cost.Attribute.Amount", 0.0f, TAG_COST, name));
    }

    /** Floored as {@link StatCost#floor}. */
    @Override
    public float amount(AbilityContext ctx) {
        return StatCost.floor(this.amount.get(ctx));
    }

    @Override
    public boolean check(AbilityContext ctx)
    {
        float cost = amount(ctx);
        if (cost <= 0.0f) return true;
        return AttributeService.getValue(ctx.getCasterRef(), ctx.getStore(), this.typeIndex) >= cost;
    }

    @Override
    public void pay(AbilityContext ctx)
    {
        float cost = amount(ctx);
        if (cost > 0.0f) AttributeService.adjustCurrent(ctx.getCasterRef(), ctx.getStore(), this.typeIndex, -cost);
    }

    @Override
    public String describe() {
        return this.typeName;
    }

    @Override
    public String resource() {
        return this.typeName;
    }
}
