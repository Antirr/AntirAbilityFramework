package me.antir.abilityframework.builtin.ability.data.unlock.requirements;

import me.antir.abilityframework.builtin.ability.api.AbilityApi;
import me.antir.abilityframework.builtin.ability.components.AbilityDataComponent;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.unlock.IRequirement;
import me.antir.abilityframework.builtin.ability.data.unlock.RequirementContext;
import me.antir.abilityframework.builtin.ability.data.unlock.RequirementText;
import me.antir.abilityframework.builtin.ability.data.unlock.Signals;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Met when a registered data key on the entity passes a threshold:
 *
 * <pre>{@code
 * { "Data": { "Key": "TechniqueLevel", "AtLeast": 5 } }
 * { "Data": { "Key": "Vows_Taken",     "AtMost": 0 } }
 * { "Data": { "Key": "Chosen_Path",    "Equals": 2 } }
 * }</pre>
 *
 * <ul>
 * <li>Reads the stored value, not the composed one: there is no cast window outside a cast.</li>
 * <li>The key must be registered at compile (keys register at module setup), else it is a typo.</li>
 * <li>A bare {@code "Data": "Key"} or {@code "Present": true} means above the key's identity;
 *     {@code "Present": false} means at or below it.</li>
 * </ul>
 */
public final class DataRequirement implements IRequirement
{
    private static final byte AT_LEAST = 0;
    private static final byte AT_MOST = 1;
    private static final byte EQUALS = 2;

    private final DataKey key;
    private final byte comparison;
    private final float threshold;
    private final String signal;

    private DataRequirement(DataKey key, byte comparison, float threshold)
    {
        this.key = key;
        this.comparison = comparison;
        this.threshold = threshold;
        this.signal = Signals.data(key.name());
    }

    @Nullable
    public static IRequirement compile(@Nullable BsonValue body, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String keyName = config != null ? Bson.str(config, "Key", "") : Bson.asString(body);
        if (keyName == null || keyName.isEmpty())
        {
            out.error("Data", "names no key; write \"Data\": { \"Key\": \"Some_Key\", \"AtLeast\": 5 }");
            return null;
        }

        DataKey key = AbilityVocabulary.key(keyName);
        if (key == null)
        {
            out.error("Data", "'" + keyName + "' is not a registered data key");
            return null;
        }

        if (config == null) return new DataRequirement(key, AT_LEAST, key.identity() + 1.0f);

        // "Present" is the "AbilityData" spelling used by skill trees.
        if (Bson.has(config, "Present"))
        {
            return Bson.bool(config, "Present", true)
                ? new DataRequirement(key, AT_LEAST, key.identity() + 1.0f)
                : new DataRequirement(key, AT_MOST, key.identity());
        }

        if (Bson.has(config, "Equals"))
            return new DataRequirement(key, EQUALS, Bson.f(config, "Equals", 0.0f));
        if (Bson.has(config, "AtMost"))
            return new DataRequirement(key, AT_MOST, Bson.f(config, "AtMost", 0.0f));

        return new DataRequirement(key, AT_LEAST, Bson.f(config, "AtLeast", key.identity() + 1.0f));
    }

    @Override
    public boolean isMet(RequirementContext ctx)
    {
        float value = AbilityApi.dataValue(ctx.access(), ctx.entity(), this.key);
        return switch (this.comparison)
        {
            case AT_MOST -> value <= this.threshold;
            // Exact: counters are integers held in floats.
            case EQUALS -> value == this.threshold;
            default -> value >= this.threshold;
        };
    }

    /** Woken by a write to the key, via {@code Unlocking.installDataObservers}. */
    @Override
    public void collectSignals(SignalSink sink) {
        sink.watch(this.signal);
    }

    @Override
    public String describe()
    {
        String name = RequirementText.pretty(this.key.name());
        String number = format(this.threshold);
        return switch (this.comparison)
        {
            case AT_MOST -> name + " at most " + number;
            case EQUALS -> name + " exactly " + number;
            default -> name + " " + number;
        };
    }

    /** Whole numbers without a trailing ".0". */
    private static String format(float value)
    {
        return value == Math.rint(value) && !Float.isInfinite(value)
            ? Integer.toString((int) value) : Float.toString(value);
    }

    public DataKey key() {
        return this.key;
    }

    @Override
    public String toString() {
        return "Data{" + this.key.name() + " " + describe() + "}";
    }
}
