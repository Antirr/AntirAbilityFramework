package me.antir.abilityframework.builtin.ability.data.actions.control;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Rolls a number and writes it to a registered key, so the rest of the program can READ what was
 * rolled.
 *
 * <pre>
 * { "Roll": { "Key": "SurgeSize", "Min": 3, "Max": 5 } }
 * { "Roll": { "Key": "SurgeSize", "Max": "2 + 0.5 * Level" } }
 * { "Roll": { "Key": "Brand", "Min": 1, "Max": 6, "Whole": true, "Target": "Target" } }
 * { "Roll": { "Key": "SurgeSize", "Min": 3, "Max": 5, "Stable": true } }
 * </pre>
 *
 * Unlike {@code Chance} and {@code Random}, the result outlives the instruction, so later formulas
 * (and a wind-down that reverts a random buff) read the same number.
 *
 * <ul>
 * <li>Uniform over {@code [Min, Max)}; {@code Whole} makes it an integer in {@code [Min, Max]}.
 *     Reversed bounds are swapped.</li>
 * <li>{@code Target} picks whose blackboard it lands on. A cast-scoped key on a non-caster target is
 *     a load error.</li>
 * <li>To roll once for a pulsing ability, put the roll before the phase (cast data survives
 *     parking), or use {@code Stable} where it cannot be hoisted.</li>
 * </ul>
 */
public final class Roll implements IAction
{
    private static final String TARGET = "Target";

    private final DataKey key;
    private final Value min;
    private final Value max;
    private final boolean whole;

    /** This authored site's salt (0 unless Stable), so two Stable rolls in one program do not always agree. */
    private final long salt;
    private final Subject subject;

    public Roll(DataKey key, Value min, Value max, boolean whole, boolean stable, Subject subject)
    {
        this.key = key;
        this.min = min;
        this.max = max;
        this.whole = whole;
        this.salt = Rolls.salt(stable);
        this.subject = subject;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        if (config == null)
        {
            out.error("Key", "Roll expects an object naming the key to write");
            return;
        }

        String name = Bson.str(config, "Key", "");
        if (name == null || name.isEmpty())
        {
            out.error("Key", "Roll needs the name of a registered data key to write the result to");
            return;
        }

        DataKey key = AbilityVocabulary.key(name);
        if (key == null)
        {
            out.error("Key", "no registered data key called '" + name + "'");
            return;
        }

        Subject subject = Subject.of(config, TARGET, out, Subject.Caster);
        if (key.isCast() && subject != Subject.Caster)
        {
            out.error("Key", "'" + name + "' is a cast-scoped key and cannot be written on "
                + subject + "; only entity-scoped keys have a value on somebody else");
            return;
        }

        out.emit(new Roll(key,
            Bson.has(config, "Min") ? out.value(Bson.get(config, "Min"), "Roll.Min", 0.0f) : Value.constant(0.0f),
            Bson.has(config, "Max") ? out.value(Bson.get(config, "Max"), "Roll.Max", 1.0f) : Value.constant(1.0f),
            Bson.bool(config, "Whole", false),
            Bson.bool(config, "Stable", false),
            subject));
    }

    // ======================== RUNNING ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        // A polling readout would otherwise re-roll the value the move is about to use.
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null) return;

        float low = this.min.get(ctx);
        float high = this.max.get(ctx);
        if (high < low)
        {
            float swap = low;
            low = high;
            high = swap;
        }

        float unit = Rolls.draw(ctx, this.salt);

        float rolled;
        if (this.whole)
        {
            // Span +1 so Max is reachable; truncation keeps every face equally likely.
            int floor = (int) Math.ceil(low);
            int span = (int) Math.floor(high) - floor + 1;
            rolled = span <= 1 ? floor : floor + Math.min(span - 1, (int) (unit * span));
        }
        else
        {
            rolled = low + unit * (high - low);
        }

        ctx.set(this.key, rolled, target);
        ctx.worked = true;
    }
}
