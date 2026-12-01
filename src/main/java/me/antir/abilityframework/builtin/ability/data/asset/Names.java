package me.antir.abilityframework.builtin.ability.data.asset;

import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonDocument;
import org.bson.BsonString;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A document's textual parameters ({@code "Names"}), substituted into the document before compile.
 *
 * <pre>
 * // Constructs/Domain_Field.json  ("Abstract": true)
 * "Names": { "ShellBlock": "Cloth_Block_Wool_White" },
 * "Structure": { "Figures": [ { "Shell": { "Radius": "@Radius", "Block": "@ShellBlock" } } ] }
 *
 * // Constructs/Blade_Shrine.json
 * { "Parent": "Domain_Field", "Names": { "ShellBlock": "Rock_Stone_Obsidian" } }
 * </pre>
 *
 * <ul>
 * <li>Unlike {@code Params} (numeric terms resolved per cast), names are text substituted before
 *     compile, since name-taking actions resolve to asset indexes at compile. So they are per file,
 *     never per spawn.</li>
 * <li>Merged key by key under {@code Parent} inheritance, so a child overrides only the names it lists.</li>
 * <li>Only a string that is exactly {@code "@Name"} for a declared name is replaced;
 *     {@code "@Radius * 2"} is a formula left for the value layer.</li>
 * </ul>
 */
public final class Names
{
    private Names() {}

    /**
     * Applies a document's own {@code Names} block to itself; returns it untouched when it has none.
     *
     * @param errors where a name that collides with a param is reported; may be null
     */
    public static BsonDocument resolve(BsonDocument body, @Nullable List<String> errors)
    {
        BsonDocument declared = Bson.doc(body, "Names");
        if (declared == null || declared.isEmpty()) return body;

        Map<String, String> bound = bind(declared, null);
        if (bound.isEmpty()) return body;

        // A spelling declared as both a Param and a Name: the Param wins and the name is dropped.
        BsonDocument params = Bson.doc(body, "Params");
        if (params != null)
        {
            for (String name : params.keySet())
            {
                if (Bson.isComment(name) || bound.remove(name) == null) continue;
                if (errors != null)
                {
                    errors.add("Names: '" + name + "' is also a Param, and a number and a word cannot"
                        + " share one spelling — the Param wins and the name is ignored");
                }
            }
        }
        if (bound.isEmpty()) return body;

        BsonValue substituted = substitute(body, bound);
        return substituted.isDocument() ? substituted.asDocument() : body;
    }

    /**
     * Reads a {@code Names} block into bindings, call-site overrides winning over defaults.
     *
     * @param set what the call site overrode, or null
     */
    public static Map<String, String> bind(@Nullable BsonDocument names, @Nullable BsonDocument set)
    {
        if (names == null || names.isEmpty()) return Map.of();

        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, BsonValue> name : names.entrySet())
        {
            if (Bson.isComment(name.getKey())) continue;

            String authored = set != null ? Bson.asString(set.get(name.getKey())) : null;
            String fallback = Bson.asString(name.getValue());
            out.put(name.getKey(), authored != null ? authored : fallback != null ? fallback : "");
        }
        return out;
    }

    /** Replaces {@code "@Name"} string leaves with what was bound, copying containers. */
    public static BsonValue substitute(BsonValue node, Map<String, String> names)
    {
        if (names.isEmpty()) return node;

        if (node.isString())
        {
            String text = node.asString().getValue();
            if (text.length() < 2 || text.charAt(0) != '@') return node;

            String bound = names.get(text.substring(1));
            return bound != null ? new BsonString(bound) : node;
        }
        if (node.isArray())
        {
            org.bson.BsonArray out = new org.bson.BsonArray();
            for (BsonValue element : node.asArray())
                out.add(substitute(element, names));
            return out;
        }
        if (node.isDocument())
        {
            BsonDocument out = new BsonDocument();
            for (Map.Entry<String, BsonValue> field : node.asDocument().entrySet())
                out.put(field.getKey(), substitute(field.getValue(), names));
            return out;
        }
        return node;
    }
}
