package me.antir.abilityframework.builtin.ability.data.movement;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.components.MovementOverrides;
import me.antir.abilityframework.data.movement.MovementFields;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A compiled movement bend: fields, modes, amounts, duration and source name. Shared by the
 * {@code Movement} verb and {@code Charge} (which holds one for the length of the hold).
 *
 * <pre>
 * "Movement": 0.35
 * "Movement": { "Speed": 0.35, "Jump": 0.5, "For": 2 }
 * "Movement": { "Source": "Stance", "Multiply": { "Fly": 2 }, "Percent": { "Ground": 0.2 } }
 * "Movement": { "Set": { "InvertedGravity": 1 } }
 * </pre>
 *
 * <ul>
 * <li>A bare number multiplies {@code Speed}. Any non-reserved key is a field or group name,
 *     multiplied. Multiply is the default because a bend is usually a restriction that must hold
 *     against additive buffs.</li>
 * <li>{@code "Source"}: the row's name; re-publishing replaces it. Defaults to the ability's.</li>
 * <li>{@code "Target"}: {@code Caster} (default) or {@code Target}.</li>
 * <li>{@code "For"}: seconds; absent means until lifted.</li>
 * <li>{@code "Percent"}: fractions that sum with other percents ({@link MovementOverrides#PERCENT}).</li>
 * <li>{@code "Multiply"}: compounding factors. {@code "Add"}: flat units. {@code "Set"}: override
 *     (the only mode allowed for boolean fields).</li>
 * </ul>
 */
public final class MovementProfile
{
    private final String source;
    private final int[] fields;
    private final byte[] modes;
    private final Value[] amounts;
    @Nullable
    private final Value duration;

    private MovementProfile(String source, int[] fields, byte[] modes, Value[] amounts, @Nullable Value duration)
    {
        this.source = source;
        this.fields = fields;
        this.modes = modes;
        this.amounts = amounts;
        this.duration = duration;
    }

    public String source() {
        return this.source;
    }

    // ======================== AUTHORING ========================
    /** Returns null after reporting an error. */
    @Nullable
    public static MovementProfile compile(@Nullable BsonValue body, AbilityCompile out, String defaultSource)
    {
        List<Integer> fields = new ArrayList<>();
        List<Byte> modes = new ArrayList<>();
        List<Value> amounts = new ArrayList<>();

        if (Bson.isScalar(body))
        {
            append(fields, modes, amounts, "Speed", MovementOverrides.MULTIPLY,
                out.value(body, "Movement.Speed", 1.0f), out);
            return finish(fields, modes, amounts, defaultSource, null, out);
        }

        BsonDocument config = Bson.asDoc(body);
        if (config == null)
        {
            out.error("Movement", "a movement bend is a number or a block of fields");
            return null;
        }

        for (Map.Entry<String, BsonValue> entry : config.entrySet())
        {
            String key = entry.getKey();
            if (Bson.isComment(key) || isReserved(key)) continue;
            append(fields, modes, amounts, key, MovementOverrides.MULTIPLY,
                out.value(entry.getValue(), "Movement." + key, 1.0f), out);
        }

        readBlock(config, "Percent", MovementOverrides.PERCENT, fields, modes, amounts, out);
        readBlock(config, "Multiply", MovementOverrides.MULTIPLY, fields, modes, amounts, out);
        readBlock(config, "Add", MovementOverrides.ADD, fields, modes, amounts, out);
        readBlock(config, "Set", MovementOverrides.SET, fields, modes, amounts, out);

        Value duration = Bson.has(config, "For") ? out.value(Bson.get(config, "For"), "Movement.For", 0.0f) : null;
        return finish(fields, modes, amounts, Bson.str(config, "Source", defaultSource), duration, out);
    }

    private static boolean isReserved(String key)
    {
        return "Source".equalsIgnoreCase(key) || "Target".equalsIgnoreCase(key) || "For".equalsIgnoreCase(key)
            || "Percent".equalsIgnoreCase(key) || "Multiply".equalsIgnoreCase(key)
            || "Add".equalsIgnoreCase(key) || "Set".equalsIgnoreCase(key);
    }

    private static void readBlock(BsonDocument config, String key, byte mode, List<Integer> fields,
                                  List<Byte> modes, List<Value> amounts, AbilityCompile out)
    {
        BsonDocument block = Bson.doc(config, key);
        if (block == null) return;

        for (Map.Entry<String, BsonValue> entry : block.entrySet())
        {
            if (Bson.isComment(entry.getKey())) continue;
            append(fields, modes, amounts, entry.getKey(), mode,
                out.value(entry.getValue(), "Movement." + key + "." + entry.getKey(),
                    mode == MovementOverrides.MULTIPLY ? 1.0f : 0.0f), out);
        }
    }

    /** Expands one authored name into the fields it covers. */
    private static void append(List<Integer> fields, List<Byte> modes, List<Value> amounts,
                               String name, byte mode, Value amount, AbilityCompile out)
    {
        int[] resolved = MovementFields.resolve(name);
        if (resolved == null)
        {
            out.error(name, "'" + name + "' is not a movement setting; the fields are: " + MovementFields.known());
            return;
        }

        for (int field : resolved)
        {
            if (MovementFields.kind(field) == MovementFields.BOOL && mode != MovementOverrides.SET)
            {
                out.error(name, MovementFields.name(field) + " is a flag; write it under \"Set\"");
                continue;
            }
            fields.add(field);
            modes.add(mode);
            amounts.add(amount);
        }
    }

    @Nullable
    private static MovementProfile finish(List<Integer> fields, List<Byte> modes, List<Value> amounts,
                                          String source, @Nullable Value duration, AbilityCompile out)
    {
        if (fields.isEmpty())
        {
            out.error("Movement", "a movement bend names at least one setting to bend");
            return null;
        }
        if (source == null || source.isEmpty())
        {
            out.error("Source", "a movement bend needs a name to stand under");
            return null;
        }

        int[] fieldArray = new int[fields.size()];
        byte[] modeArray = new byte[modes.size()];
        for (int i = 0; i < fieldArray.length; i++)
        {
            fieldArray[i] = fields.get(i);
            modeArray[i] = modes.get(i);
        }
        return new MovementProfile(source, fieldArray, modeArray, amounts.toArray(new Value[0]), duration);
    }

    /** The name an ability's bends stand under when none is authored. */
    public static String sourceFor(String abilityId) {
        return "#" + abilityId;
    }

    // ======================== APPLYING ========================
    public void apply(AbilityContext ctx, @Nullable Ref<EntityStore> target)
    {
        if (target == null) return;

        float[] resolved = new float[this.amounts.length];
        for (int i = 0; i < resolved.length; i++) resolved[i] = this.amounts[i].get(ctx);

        MovementOverrides.put(ctx.getStore(), target, ctx.tick(), ctx.tps(), this.source,
            this.fields, this.modes, resolved, this.duration != null ? this.duration.get(ctx) : 0.0f);
    }

    public void lift(AbilityContext ctx, @Nullable Ref<EntityStore> target)
    {
        if (target == null) return;
        MovementOverrides.clear(ctx.getStore(), target, ctx.tick(), this.source);
    }
}
