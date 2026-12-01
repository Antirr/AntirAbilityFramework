package me.antir.abilityframework.builtin.ability.data.actions.marker;

import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerCompiler;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerDef;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerDefs;
import me.antir.abilityframework.builtin.ability.data.marker.Marks;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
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
 * Puts an authored mark on somebody.
 *
 * <pre>
 * { "Mark": "ParryWindow" }
 * { "Mark": { "Id": "ParryWindow", "Duration": "0.2 + 0.02 * Level" } }
 * { "Mark": { "Id": "Exposed", "Target": "Target", "Data": { "Amp": "1.5 + 0.1 * Level" } } }
 * { "Mark": { "Id": "Thorns", "Duration": 6, "When": { "Damaged": [ … ] } } }
 * </pre>
 *
 * <ul>
 * <li>{@code Id}: a file under {@code Ability/Markers}, or a name this entry defines.</li>
 * <li>{@code Duration} / {@code Uses}: override the definition's.</li>
 * <li>{@code Data}: the mark's numbers, as formulas resolved by this cast (marker files hold plain
 *     numbers since they compile with no caster). The row keeps the caster's level.</li>
 * <li>{@code Target}: {@code Caster} (default) or {@code Target}.</li>
 * <li>{@code When} (or {@code On}, {@code Persist}, {@code Focus}) makes this entry the definition,
 *     winning over a file of the same name here. {@code Data} alone stands in only when no file
 *     exists; otherwise it overrides the file's numbers by name.</li>
 * </ul>
 */
public final class Mark implements IAction
{
    private final int markerId;

    /**
     * The ability whose file wrote this {@code Mark}, not the running cast's (a bundle may be shared).
     * Only a {@code Focus} definition reads it.
     */
    private final int ability;

    private final Subject subject;

    /** Null to take the definition's own. */
    @Nullable
    private final Value duration;
    @Nullable
    private final Value uses;

    @Nullable
    private final MarkerDef inline;

    /** The {@code Data} block read as a declaration; used only when no file is published under the id. */
    @Nullable
    private final MarkerDef fallback;

    private final String[] dataNames;
    private final Value[] dataValues;

    private Mark(int markerId, int ability, Subject subject, @Nullable Value duration, @Nullable Value uses,
                 @Nullable MarkerDef inline, @Nullable MarkerDef fallback, String[] dataNames, Value[] dataValues)
    {
        this.markerId = markerId;
        this.ability = ability;
        this.subject = subject;
        this.duration = duration;
        this.uses = uses;
        this.inline = inline;
        this.fallback = fallback;
        this.dataNames = dataNames;
        this.dataValues = dataValues;
    }

    /** {@code { "Mark": "ParryWindow" }}, or the object form. */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String id = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Id", null);
        if (id == null || id.isEmpty())
        {
            out.error("Id", "a Mark names the marker it places");
            return;
        }

        Value duration = Bson.has(config, "Duration") ? out.value(Bson.get(config, "Duration"), "Mark.Duration", 0.0f) : null;
        Value uses = Bson.has(config, "Uses") ? out.value(Bson.get(config, "Uses"), "Mark.Uses", 0.0f) : null;

        // Data is read twice: here as values this cast resolves, and by MarkerCompiler below as the
        // declaration when no file supplies one.
        List<String> names = new ArrayList<>();
        List<Value> values = new ArrayList<>();
        BsonDocument data = Bson.doc(config, "Data");
        if (data != null)
        {
            for (Map.Entry<String, BsonValue> field : data.entrySet())
            {
                if (Bson.isComment(field.getKey())) continue;
                names.add(field.getKey());
                values.add(out.value(field.getValue(), "Mark.Data." + field.getKey(), 0.0f));
            }
        }

        boolean defines = config != null
            && (Bson.has(config, "When") || Bson.has(config, "On") || Bson.has(config, "Persist")
                 || Bson.has(config, "Focus"));

        MarkerDef inline = null;
        MarkerDef fallback = null;
        if (config != null && (defines || data != null))
        {
            List<String> errors = new ArrayList<>();
            MarkerDef def = MarkerCompiler.compile(id, config, true, errors);
            for (String error : errors)
                out.error("Mark", error);

            if (defines) inline = def;
            else fallback = def;
        }

        out.emit(new Mark(MarkerDefs.id(id), AbilityKey.intern(out.abilityId()).index(),
            Subject.of(config, "Target", out, Subject.Caster),
            duration, uses, inline, fallback,
            names.toArray(new String[0]), values.toArray(Value.EMPTY_ARRAY)));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null || ctx.commandBuffer() == null) return;

        MarkerDef def = this.inline != null ? this.inline : MarkerDefs.byId(this.markerId);
        if (def == null) def = this.fallback;

        Marks.apply(ctx.commandBuffer(), target, ctx.tick(), ctx.tps(), this.markerId, def,
            this.duration != null ? this.duration.get(ctx) : -1.0f,
            this.uses != null ? Math.round(this.uses.get(ctx)) : -1,
            ctx.getLevel(), this.ability, ctx.getCasterRef(), resolveData(ctx, def));
    }

    /** The mark's starting numbers in slot order, or null to take the definition's defaults. */
    @Nullable
    private float[] resolveData(AbilityContext ctx, @Nullable MarkerDef def)
    {
        if (def == null || def.dataCount() == 0 || this.dataNames.length == 0) return null;

        float[] values = def.defaults().clone();
        for (int i = 0; i < this.dataNames.length; i++)
        {
            int slot = def.slotOf(this.dataNames[i]);
            if (slot >= 0 && slot < values.length) values[slot] = this.dataValues[i].get(ctx);
        }
        return values;
    }
}
