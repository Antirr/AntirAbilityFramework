package me.antir.abilityframework.builtin.ability.data.actions.control;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * A gate that passes with a probability.
 *
 * <pre>
 * { "Chance": 0.25 }
 * { "Chance": { "Odds": "0.1 + 0.02 * Level" } }
 * { "Chance": { "Odds": 0.3, "Why": "the strike did not catch" } }
 * { "Chance": { "Odds": 0.3, "Stable": true } }
 * </pre>
 *
 * A {@code Require} that passes with a probability: a miss sets {@code blocked} and stands the cast
 * down.
 *
 * <ul>
 * <li>{@code Odds} is a {@link Value}; results outside 0..1 are clamped.</li>
 * <li>{@code Stable} derives the roll from the cast and caster instead of the advancing stream, so a
 *     gate inside a pulse answers the same on every beat. Each Stable site has its own salt.</li>
 * <li>Probes roll too, so a readout polling a proc-gated move flickers; gate displayed moves on
 *     something knowable. The stream is seeded per tick, so a probe and its cast agree.</li>
 * </ul>
 */
public final class Chance implements IAction
{
    private final Value odds;

    /** What a miss reports. */
    private final String why;

    /** This authored site's salt (0 unless Stable), so two Stable gates in one program do not always agree. */
    private final long salt;

    public Chance(Value odds, String why, boolean stable)
    {
        this.odds = odds;
        this.why = why;
        this.salt = Rolls.salt(stable);
    }

    // ======================== AUTHORING ========================
    /** {@code { "Chance": 0.25 }}, or the object form. */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        BsonValue authored = Bson.isScalar(body) ? body : Bson.get(config, "Odds");
        if (authored == null || authored.isNull())
        {
            out.error("Odds", "Chance needs a probability between 0 and 1");
            return;
        }

        String why = Bson.str(config, "Why", "");
        out.emit(new Chance(out.value(authored, "Chance.Odds", 0.0f),
            why == null || why.isEmpty() ? "chance" : why,
            Bson.bool(config, "Stable", false)));
    }

    // ======================== RUNNING ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        float odds = this.odds.get(ctx);
        // "Always" and "never" draw nothing, so they do not advance the stream under a later roll.
        if (odds >= 1.0f) return;

        if (odds <= 0.0f || Rolls.draw(ctx, this.salt) >= odds)
        {
            if (ctx.blocked == null) ctx.blocked = this.why;
            ctx.stop(AbilityContext.END_REFUSED);
        }
    }
}
