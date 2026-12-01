package me.antir.abilityframework.builtin.ability.data.actions.control;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Predicate;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Stands the cast down unless a condition holds.
 *
 * <pre>
 * { "Require": "Stat.Percent.Health &lt; 1" }
 * { "Require": "Stat.Target.Percent.Health &gt;= 0.5" }
 * { "Require": [ "Level &gt;= 3", "$Output &gt; 1.2" ] }
 * </pre>
 *
 * The general guard: anything the value layer can read can be required, so a new thing to guard on
 * is a new term rather than a new verb. Unlike a {@code Resources} cost it is not hoisted to the gate;
 * it runs where it stands and stops only what encloses it.
 */
public final class Require implements IAction
{
    private final Predicate condition;
    /** The authored text, so a refusal names what failed. */
    private final String describe;

    public Require(Predicate condition, String describe)
    {
        this.condition = condition;
        this.describe = describe;
    }

    /**
     * {@code { "Require": "Stat.Percent.Health < 1" }}, or a list. A list emits one guard per entry
     * so the refusal names which condition failed.
     */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        List<BsonValue> conditions = Bson.asList(body);
        if (conditions.isEmpty())
        {
            out.error("Require", "needs a condition, like \"Stat.Percent.Health < 1\"");
            return;
        }

        for (BsonValue condition : conditions)
        {
            String text = Bson.asString(condition);
            if (text == null || text.isEmpty())
            {
                out.error("Require", "a condition is a string, like \"Stat.Percent.Health < 1\"");
                continue;
            }
            out.emit(new Require(out.predicate(condition, "Require"), text));
        }
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (this.condition.test(ctx)) return;

        if (ctx.blocked == null) ctx.blocked = this.describe;
        ctx.stop(AbilityContext.END_REFUSED);
    }
}
