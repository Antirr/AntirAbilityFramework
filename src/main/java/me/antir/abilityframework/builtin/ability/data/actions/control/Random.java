package me.antir.abilityframework.builtin.ability.data.actions.control;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Runs exactly ONE of its choices, picked in proportion to their weights.
 *
 * <pre>
 * { "Random": [
 *     { "Weight": 3, "Do": [ { "ModifyStat": { "Stat": "Health", "Amount": 50 } } ] },
 *     { "Weight": 1, "Do": [ { "Mark": "Transcendent" } ] } ] }
 *
 * { "Random": { "Choices": [
 *     { "Weight": "$Verdict_Acquittal", "Do": [ … ] },
 *     { "Weight": "$Verdict_Execution", "Do": [ … ] } ] } }
 * </pre>
 *
 * <ul>
 * <li>Weights are {@link Value}s re-read on every execution and relative to their total. A weight
 *     at or below zero is out of the draw; all out is a quiet no-op.</li>
 * <li>The chosen branch runs inside this cast: if it stands the cast down, the surrounding list
 *     stops too.</li>
 * <li>{@code "Stable": true} derives the pick from the cast and caster, so a pulse keeps the same
 *     branch every beat (unless the live weights re-order the table).</li>
 * <li>A probe picks nothing, so it neither commits a branch nor burns a draw.</li>
 * </ul>
 */
public final class Random implements IAction
{
    private record Choice(Value weight, ActionList actions) {}

    private final Choice[] choices;

    /** This authored site's salt (0 unless Stable), so two Stable tables in one program do not always agree. */
    private final long salt;

    public Random(Choice[] choices, boolean stable)
    {
        this.choices = choices;
        this.salt = Rolls.salt(stable);
    }

    // ======================== AUTHORING ========================
    /** {@code { "Random": [ … ] }}, or the object form with {@code Choices}. */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonValue authored = body;
        BsonDocument config = Bson.asDoc(body);
        if (config != null && Bson.has(config, "Choices")) authored = Bson.get(config, "Choices");

        List<BsonValue> rows = Bson.asList(authored);
        if (rows.isEmpty())
        {
            out.error("Choices", "a random table needs at least one choice");
            return;
        }

        List<Choice> choices = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++)
        {
            BsonDocument row = Bson.asDoc(rows.get(i));
            if (row == null)
            {
                out.error("Choices", "choice " + i + " is not an object with a Do");
                return;
            }

            ActionList list = out.block(Bson.get(row, "Do"), "Choices[" + i + "]/Do");
            if (list.isEmpty())
            {
                out.error("Choices", "choice " + i + " has no Do — a branch that does nothing is a "
                    + "weight that should simply be left out");
                return;
            }

            choices.add(new Choice(
                Bson.has(row, "Weight")
                    ? out.value(Bson.get(row, "Weight"), "Choices[" + i + "]/Weight", 1.0f)
                    : Value.constant(1.0f),
                list));
        }

        out.emit(new Random(choices.toArray(new Choice[0]), Bson.bool(config, "Stable", false)));
    }

    // ======================== RUNNING ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        // Resolved once: a live formula could change between the totalling and picking passes.
        float[] weights = new float[this.choices.length];
        double total = 0.0;
        for (int i = 0; i < this.choices.length; i++)
        {
            weights[i] = Math.max(0.0f, this.choices[i].weight().get(ctx));
            total += weights[i];
        }
        if (total <= 0.0) return;

        double roll = Rolls.draw(ctx, this.salt) * total;
        int picked = -1;
        for (int i = 0; i < weights.length; i++)
        {
            if (weights[i] <= 0.0f) continue;

            picked = i;
            roll -= weights[i];
            if (roll < 0.0) break;
        }

        // Falls back to the last eligible row if float rounding runs the roll past the end.
        if (picked >= 0) this.choices[picked].actions().run(ctx);
    }
}
