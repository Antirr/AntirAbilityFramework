package me.antir.abilityframework.builtin.ability.data.unlock;

import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads an authored {@code Unlock} block into an {@link UnlockGate}. A requirement is
 * {@code { "<Kind>": ... }}, dispatched through the {@code AbilityVocabulary} requirement registry.
 *
 * <pre>{@code
 * "Unlock": [
 *   { "Ability": "Pull_Orb" },
 *   { "Ability": { "Id": "Push_Orb", "Level": 3 } },
 *   { "Data": { "Key": "TechniqueLevel", "AtLeast": 5 } }
 * ]
 * }</pre>
 *
 * <p>The long form adds flags ({@code "Auto"}: grant itself once met):
 *
 * <pre>{@code
 * "Unlock": {
 *   "Auto": true,
 *   "Require": [ { "Ability": { "Id": "Pull_Orb", "Level": 5 } } ]
 * }
 * }</pre>
 *
 * <p>A requirement may also name its kind in a {@code "Type"} field with its configuration beside it
 * (used by {@code Server/SkillTrees} and item wield gates); prefer the key form for new content:
 *
 * <pre>{@code
 * "Requirements": [
 *   { "Type": "Grade", "AtLeast": "Grade_One" },
 *   { "Type": "SkillNode", "Node": "Control", "AtLeast": 2 }
 * ]
 * }</pre>
 *
 * <p>An unknown kind, empty entry, or entry naming two kinds is reported and dropped; the ability
 * still compiles.
 */
public final class UnlockCompiler
{
    private UnlockCompiler() {}

    /**
     * Compiles a whole {@code Unlock} block.
     *
     * @param field where errors are reported: {@code "Unlock"}, or the move's path
     * @return the gate, or {@link UnlockGate#OPEN} when nothing was authored
     */
    public static UnlockGate compile(@Nullable BsonValue authored, AbilityCompile out, String field)
    {
        if (authored == null || authored.isNull()) return UnlockGate.OPEN;

        boolean auto = false;
        BsonValue entries = authored;

        BsonDocument config = Bson.asDoc(authored);
        // Long form: an object holding Require. A bare object without it is one unlisted requirement.
        if (config != null && Bson.has(config, "Require"))
        {
            auto = Bson.bool(config, "Auto", false);
            entries = Bson.get(config, "Require");
        }

        List<IRequirement> requirements = requirements(entries, out, field);
        if (requirements.isEmpty())
        {
            if (auto)
            {
                out.error(field, "declares \"Auto\" with no requirements; an ungated ability would be"
                    + " granted to everybody");
            }
            return UnlockGate.OPEN;
        }
        return UnlockGate.of(requirements, auto);
    }

    /**
     * Compiles a list of requirement entries; also used by combinators.
     *
     * @param field the path segment to report under, or {@code ""} when a combinator's builder
     *              already runs under its own pushed key
     */
    public static List<IRequirement> requirements(@Nullable BsonValue authored, AbilityCompile out, String field)
    {
        // Type-form combinators carry children under "Requirements": { "Type": "Any", "Requirements": [...] }.
        BsonDocument wrapper = Bson.asDoc(authored);
        if (wrapper != null && Bson.has(wrapper, "Requirements")) authored = Bson.get(wrapper, "Requirements");

        List<BsonValue> entries = Bson.asList(authored);
        if (entries.isEmpty()) return new ArrayList<>(0);

        List<IRequirement> requirements = new ArrayList<>(entries.size());
        boolean pushed = field != null && !field.isEmpty();
        if (pushed) out.push(field);
        try
        {
            for (BsonValue entry : entries)
            {
                IRequirement requirement = one(entry, out);
                if (requirement != null) requirements.add(requirement);
            }
        }
        finally
        {
            if (pushed) out.pop();
        }
        return requirements;
    }

    /** Compiles one {@code { "<Kind>": ... }} or {@code { "Type": "<Kind>", ... }} entry. */
    @Nullable
    private static IRequirement one(@Nullable BsonValue entry, AbilityCompile out)
    {
        BsonDocument document = Bson.asDoc(entry);
        if (document == null)
        {
            out.error("Require", "every requirement is an object naming its kind,"
                + " like { \"Ability\": \"Some_Id\" }");
            return null;
        }

        // Flat form: the builder receives the whole document, config beside "Type".
        BsonValue typed = Bson.get(document, "Type");
        if (typed != null && typed.isString())
        {
            String kind = typed.asString().getValue();
            return build(kind, document, out);
        }

        String kind = null;
        for (String key : document.keySet())
        {
            if (Bson.isComment(key)) continue;
            if (kind != null)
            {
                out.error(kind, "and '" + key + "' are both named by one requirement;"
                    + " write them as two entries");
                return null;
            }
            kind = key;
        }

        if (kind == null)
        {
            out.error("Require", "is an empty object and names no requirement kind");
            return null;
        }

        return build(kind, document.get(kind), out);
    }

    @Nullable
    private static IRequirement build(String kind, @Nullable BsonValue body, AbilityCompile out)
    {
        AbilityVocabulary.RequirementBuilder builder = AbilityVocabulary.requirement(kind);
        if (builder == null)
        {
            out.error(kind, "is not a requirement kind. Known kinds: "
                + String.join(", ", AbilityVocabulary.requirementKinds()));
            return null;
        }

        out.push(kind);
        try
        {
            return builder.build(body, out);
        }
        finally
        {
            out.pop();
        }
    }
}
