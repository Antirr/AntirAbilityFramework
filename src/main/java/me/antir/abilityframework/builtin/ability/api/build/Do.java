package me.antir.abilityframework.builtin.ability.api.build;

import org.bson.BsonArray;
import org.bson.BsonBoolean;
import org.bson.BsonDocument;
import org.bson.BsonDouble;
import org.bson.BsonInt32;
import org.bson.BsonInt64;
import org.bson.BsonNull;
import org.bson.BsonString;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Builds instruction documents ({@code { "<Verb>": <body> }}) in Java; they compile exactly as JSON.
 *
 * <pre>{@code
 * Definitions.ability("npc_slam")
 *     .tags("npc")
 *     .step(Do.animation("Slam"))
 *     .step(Do.verb("DealDamage").set("Amount", 12).set("Radius", 3.5f))
 *     .step(ctx -> ctx.stop(AbilityContext.END_FINISHED))
 *     .register();
 * }</pre>
 *
 * <ul>
 * <li>{@link #verb} reaches any verb, including host-registered ones; the shortcuts cover common verbs.</li>
 * <li>Values are {@code Object} because a field may be a literal or a formula string
 *     ({@code "8 + 2 * Level"}).</li>
 * </ul>
 */
public final class Do
{
    private Do() {}

    // ======================== THE GENERAL FORM ========================
    public static Instr verb(String key) {
        return new Instr(key);
    }

    /** A single-value body: {@code { "Delay": 0.5 }}. */
    public static BsonDocument verb(String key, @Nullable Object body) {
        return new BsonDocument(key, value(body));
    }

    /** A {@code Code} step running a callback registered under {@code name}. */
    public static BsonDocument code(String name) {
        return verb("Code", name);
    }

    // ======================== SHORTCUTS ========================
    public static BsonDocument animation(String clip) {
        return verb("PlayAnimation", clip);
    }

    public static BsonDocument stopAnimation(String clip) {
        return verb("StopAnimation", clip);
    }

    public static BsonDocument sound(String sound) {
        return verb("PlaySound", sound);
    }

    public static BsonDocument delay(Object seconds) {
        return verb("Delay", seconds);
    }

    public static BsonDocument stop() {
        return verb("Stop", true);
    }

    public static Instr dealDamage(Object amount) {
        return verb("DealDamage").set("Amount", amount);
    }

    public static Instr knockback(Object force) {
        return verb("Knockback").set("Force", force);
    }

    public static Instr applyEffect(String effect) {
        return verb("ApplyEffect").set("Effect", effect);
    }

    public static Instr removeEffect(String effect) {
        return verb("RemoveEffect").set("Effect", effect);
    }

    public static Instr modifyStat(String stat, Object amount) {
        return verb("ModifyStat").set("Stat", stat).set("Amount", amount);
    }

    public static Instr notify(String text) {
        return verb("Notify").set("Text", text);
    }

    public static Instr query(String source) {
        return verb("Query").set("Source", source);
    }

    public static Instr particle(String particle) {
        return verb("SpawnParticle").set("Particle", particle);
    }

    /** A guard: the steps run only while the expression holds. */
    public static Instr when(String expression) {
        return verb("If").set("Is", expression);
    }

    // ======================== VALUES ========================
    /** Numbers keep their width: some readers treat int and double differently. */
    public static BsonValue value(@Nullable Object raw)
    {
        return switch (raw)
        {
            case null -> BsonNull.VALUE;
            case BsonValue bson -> bson;
            case String text -> new BsonString(text);
            case Integer number -> new BsonInt32(number);
            case Long number -> new BsonInt64(number);
            case Float number -> new BsonDouble(number);
            case Double number -> new BsonDouble(number);
            case Boolean flag -> BsonBoolean.valueOf(flag);
            case Collection<?> items -> array(items);
            case Object[] items -> array(List.of(items));
            default -> throw new IllegalArgumentException("a " + raw.getClass().getSimpleName()
                + " has no document form; pass a String, a number, a boolean, a list, or a BsonValue");
        };
    }

    public static BsonArray array(Collection<?> items)
    {
        List<BsonValue> out = new ArrayList<>(items.size());
        for (Object item : items) out.add(value(item));
        return new BsonArray(out);
    }

    /** An instruction under construction; builder methods accept it wherever a document goes. */
    public static final class Instr
    {
        private final String key;
        private final BsonDocument body = new BsonDocument();

        private Instr(String key)
        {
            if (key == null || key.isEmpty()) throw new IllegalArgumentException("an instruction needs a verb");
            this.key = key;
        }

        public Instr set(String field, @Nullable Object raw)
        {
            this.body.put(field, value(raw));
            return this;
        }

        /** A nested instruction list ({@code Do}, {@code Then}). */
        public Instr steps(String field, Collection<BsonDocument> steps)
        {
            this.body.put(field, new BsonArray(List.copyOf(steps)));
            return this;
        }

        public BsonDocument document() {
            return new BsonDocument(this.key, this.body);
        }
    }
}
