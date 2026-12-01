package me.antir.abilityframework.builtin.ability.data.actions.state;

import me.antir.abilityframework.builtin.ability.api.AbilityApi;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.ValueOverridesComponent;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.builtin.ability.data.values.ValueModifier;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Changes compiled numbers, on the caster or on whoever this ability just hit.
 *
 * <pre>
 * // Everything you cast costs a quarter more for ten seconds, and it survives a relog.
 * { "Modifier": { "Source": "Overtaxed", "All": [ "Cost" ], "Mult": 1.25,
 *                 "Duration": 10, "Target": "Target" } }
 *
 * // Cursed energy specifically, and only while a stance holds it.
 * { "Modifier": { "Source": "Focus", "All": [ "Cost", "CursedEnergy" ], "Mult": 0.75 } }
 *
 * // Cooldowns, which no cost modifier touches.
 * { "Modifier": { "Source": "Sluggish", "All": [ "Cooldown" ], "Mult": 1.5, "Duration": 20 } }
 *
 * // One number of one move.
 * { "Modifier": { "Source": "Vow", "Match": "#Blade_Shrine/Cast/Damage", "Mult": 2 } }
 *
 * // And lifting one.
 * { "Modifier": { "Source": "Focus", "Remove": true } }
 * </pre>
 *
 * <ul>
 * <li>{@code Source}: the holder; re-granting the same source replaces rather than stacks.</li>
 * <li>{@code Match}: a field path ({@code #Damage}, {@code #Fire_Ball/Cast/Damage}, default
 *     {@code #*}).</li>
 * <li>{@code All} / {@code Any}: tags a number must carry all / one of ({@code Cost}, a resource,
 *     {@code Cooldown}, or an ability tag).</li>
 * <li>{@code Add} / {@code Mult}: {@code (number + Add) x Mult}, adds before multipliers.</li>
 * <li>{@code Duration}: seconds; absent or 0 holds until removed. Timed modifiers are saved with
 *     the remainder; indefinite ones are not (their holder re-grants them).</li>
 * <li>{@code ReduceOnly}: can only lower the number.</li>
 * </ul>
 *
 * Standing facts (attributes, traits) grant through {@code ValueModifier} by their owner, not through
 * an ability file.
 */
public final class Modifier implements IAction
{
    private final String source;
    private final String path;
    private final String[] all;
    private final String[] any;

    @Nullable
    private final Value add;
    @Nullable
    private final Value mult;
    @Nullable
    private final Value duration;

    private final boolean reduceOnly;
    private final boolean remove;
    private final Subject subject;

    public Modifier(String source, String path, String[] all, String[] any, @Nullable Value add,
                    @Nullable Value mult, @Nullable Value duration, boolean reduceOnly,
                    boolean remove, Subject subject)
    {
        this.source = source;
        this.path = path;
        this.all = all;
        this.any = any;
        this.add = add;
        this.mult = mult;
        this.duration = duration;
        this.reduceOnly = reduceOnly;
        this.remove = remove;
        this.subject = subject;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String source = Bson.str(config, "Source", "");
        if (source == null || source.isEmpty())
        {
            out.error("Source", "a modifier names who is holding it, so something can lift it again");
            return;
        }

        boolean remove = Bson.bool(config, "Remove", false);
        if (remove)
        {
            out.emit(new Modifier(source, "#*", new String[0], new String[0], null, null, null,
                false, true, Subject.of(config, "Target", out, Subject.Caster)));
            return;
        }

        Value add = Bson.has(config, "Add") ? out.value(Bson.get(config, "Add"), "Modifier.Add", 0.0f) : null;
        Value mult = Bson.has(config, "Mult") ? out.value(Bson.get(config, "Mult"), "Modifier.Mult", 1.0f) : null;
        Value duration = Bson.has(config, "Duration")
            ? out.value(Bson.get(config, "Duration"), "Modifier.Duration", 0.0f) : null;

        if (add == null && mult == null)
        {
            out.error("Modifier", "'" + source + "' changes nothing: it needs an Add or a Mult");
            return;
        }

        out.emit(new Modifier(source, Bson.str(config, "Match", "#*"),
            strings(config, "All"), strings(config, "Any"), add, mult, duration,
            Bson.bool(config, "ReduceOnly", false), false,
            Subject.of(config, "Target", out, Subject.Caster)));
    }

    private static String[] strings(@Nullable BsonDocument config, String key)
    {
        return Bson.list(config, key).stream().map(Bson::asString)
            .filter(spelling -> spelling != null && !spelling.isEmpty()).toArray(String[]::new);
    }

    // ======================== RUNNING ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null || !target.isValid()) return;

        if (this.remove)
        {
            AbilityApi.revokeOverrides(ctx.getStore(), target, this.source);
            return;
        }

        ValueModifier modifier = ValueModifier.from(this.source)
            .match(this.path)
            .all(this.all)
            .any(this.any)
            .add(this.add != null ? this.add.get(ctx) : 0.0f)
            .mult(this.mult != null ? this.mult.get(ctx) : 1.0f)
            .seconds(this.duration != null ? this.duration.get(ctx) : 0.0f);

        if (this.reduceOnly) modifier.reduceOnly();

        modifier.grant(ctx.getStore(), target, ctx.tick(), ctx.tps());
    }
}
