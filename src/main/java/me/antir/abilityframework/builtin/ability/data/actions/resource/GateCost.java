package me.antir.abilityframework.builtin.ability.data.actions.resource;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Predicate;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * A condition the cast has to satisfy, priced as nothing.
 *
 * <pre>
 * "Resources": { "Gate": "Held.Compressed_Blood &gt;= 1" }
 * "Resources": { "Gate": { "If":     "Held.Compressed_Blood &gt;= 1",
 *                          "Says":   "No compressed blood",
 *                          "Unless": "Marker.Piercing_Blood_Open" } }
 * </pre>
 *
 * A {@code Require} asked one stage earlier: as an {@link ICost} it is hoisted into
 * {@code Program.requirements()}, so a fact true before the press refuses through the standard
 * channels (greyed tile, flash, notice). Spends nothing; {@link #resource} is blank.
 *
 * <ul>
 * <li>{@code Says}: the refusal text (defaults to the expression).</li>
 * <li>{@code Unless}: exemption, e.g. so a toggle's closing press is not refused by the opening
 *     press's requirement.</li>
 * </ul>
 */
public final class GateCost implements ICost
{
    private final Predicate condition;
    @Nullable
    private final Predicate unless;
    /** The refusal text. */
    private final String describe;

    public GateCost(Predicate condition, @Nullable Predicate unless, String describe)
    {
        this.condition = condition;
        this.unless = unless;
        this.describe = describe;
    }

    /** {@code "Gate": "Held.Compressed_Blood >= 1"}, or the object form. */
    @Nullable
    public static GateCost compile(@Nullable BsonValue body, AbilityCompile out, boolean abilityScoped)
    {
        BsonValue condition = body;
        BsonValue unless = null;
        String says = null;

        BsonDocument config = Bson.asDoc(body);
        if (config != null)
        {
            condition = Bson.get(config, "If");
            unless = Bson.get(config, "Unless");
            says = Bson.str(config, "Says", null);
        }

        String text = Bson.asString(condition);
        if (text == null || text.isEmpty())
        {
            out.error("Gate", "needs a condition, like \"Held.Compressed_Blood >= 1\"");
            return null;
        }

        return new GateCost(out.predicate(condition, "Gate"),
            unless == null ? null : out.predicate(unless, "Gate.Unless"),
            says == null || says.isEmpty() ? text : says);
    }

    @Override
    public boolean check(AbilityContext ctx)
    {
        if (this.unless != null && this.unless.test(ctx)) return true;
        return this.condition.test(ctx);
    }

    @Override
    public void pay(AbilityContext ctx) {}

    @Override
    public String describe() {
        return this.describe;
    }
}
