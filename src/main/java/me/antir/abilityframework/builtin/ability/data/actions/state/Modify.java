package me.antir.abilityframework.builtin.ability.data.actions.state;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.Map;

/**
 * Writes registered keys.
 *
 * <pre>
 * { "Modify": { "Charge": { "Add": 1 }, "Output": 1.5 } }
 * { "Modify": { "Target": "Owner", "FlameKindling": { "Add": 3 } } }
 * </pre>
 *
 * <ul>
 * <li>A key the ability does not declare is silently not written.</li>
 * <li>{@code value = base x PI(window contributions)}. {@code Set}/{@code Add} write the base,
 *     {@code Mult} compounds on it, {@code OverrideMult} replaces one window's contribution (all
 *     steps of a charge share a window, so the tier reached counts alone). Read-time host modifiers
 *     are a further layer this cannot erase.</li>
 * <li>A scalar body means {@code Add}.</li>
 * <li>{@code Target}: one subject for the whole block. Cast keys and {@code OverrideMult} are
 *     caster-only (load error otherwise).</li>
 * </ul>
 */
public final class Modify implements IAction
{
    /** The one field in the block that is not a key. */
    private static final String TARGET = "Target";

    private final DataKey key;

    @Nullable
    private final Value set;
    @Nullable
    private final Value add;
    @Nullable
    private final Value mult;
    @Nullable
    private final Value overrideMult;

    /** The {@code OverrideMult} window, one per authored entry, assigned by the compiler. */
    private final int window;

    private final Subject subject;

    public Modify(DataKey key, @Nullable Value set, @Nullable Value add, @Nullable Value mult,
                  @Nullable Value overrideMult, int window, Subject subject)
    {
        this.key = key;
        this.set = set;
        this.add = add;
        this.mult = mult;
        this.overrideMult = overrideMult;
        this.window = window;
        this.subject = subject;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        if (config == null)
        {
            out.error("Modify", "expects an object of key names");
            return;
        }

        Subject subject = Subject.of(config, "Target", out, Subject.Caster);

        int window = out.window();
        for (Map.Entry<String, BsonValue> write : config.entrySet())
        {
            if (Bson.isComment(write.getKey()) || TARGET.equals(write.getKey())) continue;

            DataKey key = AbilityVocabulary.key(write.getKey());
            if (key == null)
            {
                out.error(write.getKey(), "no registered data key by that name");
                continue;
            }

            if (key.isCast() && subject != Subject.Caster)
            {
                out.error(write.getKey(), "is a cast-scoped key and cannot be written on "
                    + subject + "; only entity-scoped keys have a value on somebody else");
                continue;
            }

            BsonValue authored = write.getValue();
            if (Bson.isScalar(authored))
            {
                out.emit(new Modify(key, null, out.value(authored, write.getKey(), 0.0f), null, null, window, subject));
                continue;
            }

            BsonDocument ops = Bson.asDoc(authored);
            Value overrideMult = optional(ops, "OverrideMult", write.getKey(), out);
            if (overrideMult != null && subject != Subject.Caster)
            {
                out.error(write.getKey() + ".OverrideMult", "is a contribution to THIS cast's windows"
                    + " and cannot be applied to " + subject + "; write Mult to compound on their base");
                continue;
            }

            out.emit(new Modify(key,
                optional(ops, "Set", write.getKey(), out),
                optional(ops, "Add", write.getKey(), out),
                optional(ops, "Mult", write.getKey(), out),
                overrideMult,
                window, subject));
        }
    }

    @Nullable
    private static Value optional(@Nullable BsonDocument ops, String op, String field, AbilityCompile out) {
        return Bson.has(ops, op) ? out.value(Bson.get(ops, op), field + "." + op, 0.0f) : null;
    }

    /** Only cast-scoped keys need a slot. */
    @Override
    public void declare(java.util.function.IntConsumer out)
    {
        if (this.key.isCast()) out.accept(this.key.id());
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        // Null for the caster keeps AbilityContext's cached component handle.
        Ref<EntityStore> target = null;
        if (this.subject != Subject.Caster)
        {
            target = this.subject.resolve(ctx);
            if (target == null) return;
        }

        // Set before scaling, whatever order the keys were authored in.
        if (this.set != null) ctx.set(this.key, this.set.get(ctx), target);
        if (this.add != null) ctx.add(this.key, this.add.get(ctx), target);
        if (this.mult != null) ctx.multiply(this.key, this.mult.get(ctx), target);
        // Caster-only (compile check).
        if (this.overrideMult != null)
            ctx.overrideMult(this.key, this.window, this.overrideMult.get(ctx));
    }
}
