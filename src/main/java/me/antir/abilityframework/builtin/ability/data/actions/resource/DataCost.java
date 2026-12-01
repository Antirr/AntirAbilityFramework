package me.antir.abilityframework.builtin.ability.data.actions.resource;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Spends an entity-scoped {@link DataKey}: an ability-layer pool with no stat asset, networking or
 * regen policy (a technique's private ammunition).
 *
 * <pre>
 * "Resources": { "Data": { "Key": "FlameKindling", "Amount": "@Entry" } }
 * "Resources": { "Data": [ { "Key": "Momentum", "Amount": 1 },
 *                          { "Key": "Souls",    "Amount": "2 + Level" } ] }
 * </pre>
 *
 * Unlike {@link StatCost} there is no {@link StatCost#MIN_COST} floor; fractional prices are legal.
 */
public final class DataCost implements ICost
{
    private final DataKey key;
    private final Value amount;

    public DataCost(DataKey key, Value amount)
    {
        this.key = key;
        this.amount = amount;
    }

    // ======================== AUTHORING ========================
    /** {@code "Data": { "Key": "FlameKindling", "Amount": 45 }}. */
    @Nullable
    public static ICost compile(@Nullable BsonValue body, AbilityCompile out, boolean abilityScoped)
    {
        BsonDocument config = Bson.asDoc(body);
        String name = Bson.str(config, "Key", "");
        if (name == null || name.isEmpty())
        {
            out.error("Data", "names no key; write \"Data\": { \"Key\": \"Some_Key\", \"Amount\": 5 }");
            return null;
        }

        DataKey key = AbilityVocabulary.key(name);
        if (key == null)
        {
            // Keys are registered before any asset compiles, so this is a typo.
            out.error("Key", "'" + name + "' is not a registered data key");
            return null;
        }

        // A cast key does not exist yet when the gate asks.
        if (key.isCast())
        {
            out.error("Key", "'" + name + "' is cast-scoped and cannot be spent; a resource has to"
                + " outlive the cast that pays it");
            return null;
        }

        return new DataCost(key, out.value(Bson.get(config, "Amount"), "Data.Amount", 0.0f));
    }

    // ======================== THE CONTRACT ========================
    @Override
    public float amount(AbilityContext ctx)
    {
        float value = this.amount.get(ctx);
        return value <= 0.0f ? 0.0f : value;
    }

    @Override
    public boolean check(AbilityContext ctx)
    {
        float cost = amount(ctx);
        if (cost <= 0.0f) return true;

        return ctx.get(this.key) >= cost;
    }

    @Override
    public void pay(AbilityContext ctx)
    {
        float cost = amount(ctx);
        if (cost <= 0.0f) return;

        // add, not set: the key's min clamps, so two drains in one tick cannot go negative.
        ctx.add(this.key, -cost);
    }

    @Override
    public String describe() {
        return this.key.name();
    }

    @Override
    public String resource() {
        return this.key.name();
    }
}
