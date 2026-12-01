package me.antir.abilityframework.data.asset;

import org.bson.BsonArray;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Read helpers over the raw authored document.
 *
 * <p>The grammar is KEY-dispatched — an instruction is {@code { "<Verb>": { … } }} — so an ability
 * file cannot be projected onto Java fields without freezing the vocabulary, and nothing may require
 * a {@code "Type"} discriminator. The store keeps the document; the compiler owns the grammar.
 *
 * <p>Everything here is load-time only. Nothing in this class runs on a tick.
 */
public final class Bson
{
    public static final BsonDocument EMPTY_DOC = new BsonDocument();

    private Bson() {}

    // ======================== PRESENCE ========================
    public static boolean has(@Nullable BsonDocument doc, String key) {
        return doc != null && doc.containsKey(key) && !doc.get(key).isNull();
    }

    /**
     * A {@code $}-prefixed key is a note to the reader, not content.
     *
     * <p>The grammar has several places where EVERY key of an object is meaningful — a verb name, a
     * step name, a data key. In all of those an annotation would otherwise be compiled as the thing
     * it sits beside, which is how a comment turns into "an entry names one verb, but both
     * '$Comment' and 'Charge' are present".
     */
    public static boolean isComment(@Nullable String key) {
        return key != null && !key.isEmpty() && key.charAt(0) == '$';
    }

    @Nullable
    public static BsonValue get(@Nullable BsonDocument doc, String key) {
        return doc == null ? null : doc.get(key);
    }

    // ======================== SCALARS ========================
    @Nullable
    public static String str(@Nullable BsonDocument doc, String key, @Nullable String fallback)
    {
        BsonValue value = get(doc, key);
        return value == null || !value.isString() ? fallback : value.asString().getValue();
    }

    @Nullable
    public static String asString(@Nullable BsonValue value) {
        return value != null && value.isString() ? value.asString().getValue() : null;
    }

    public static float f(@Nullable BsonDocument doc, String key, float fallback)
    {
        BsonValue value = get(doc, key);
        return value == null ? fallback : asFloat(value, fallback);
    }

    public static float asFloat(@Nullable BsonValue value, float fallback)
    {
        if (value == null || !value.isNumber()) return fallback;
        return (float) value.asNumber().doubleValue();
    }

    public static int i(@Nullable BsonDocument doc, String key, int fallback)
    {
        BsonValue value = get(doc, key);
        if (value == null || !value.isNumber()) return fallback;
        return value.asNumber().intValue();
    }

    public static boolean bool(@Nullable BsonDocument doc, String key, boolean fallback)
    {
        BsonValue value = get(doc, key);
        if (value == null) return fallback;
        if (value.isBoolean()) return value.asBoolean().getValue();
        if (value.isNumber()) return value.asNumber().intValue() != 0;
        return fallback;
    }

    /**
     * An engine enum named in the author's spelling, case-insensitively, or null when nothing
     * matches.
     *
     * <p>Absent and MISSPELLED both answer null, deliberately: the caller already knows which it was
     * from {@link #has}, and the two want different treatment — one takes a default silently, the
     * other is a load error. Folding them together here would make every caller that wanted the
     * error accept the default instead.
     */
    @Nullable
    public static <E extends Enum<E>> E enumOf(Class<E> type, @Nullable BsonDocument doc, String key)
    {
        String authored = str(doc, key, null);
        if (authored == null || authored.isEmpty()) return null;

        for (E constant : type.getEnumConstants())
        {
            if (constant.name().equalsIgnoreCase(authored)) return constant;
        }
        return null;
    }


    /**
     * The message to hand {@code out.error} when an authored WORD is none of the ones a verb accepts
     * — {@code Knockback}'s {@code Space}, {@code ApplyVelocity}'s {@code Mode}, and every other key a
     * compile reads with {@link #str} or {@link #enumOf} rather than through the value layer.
     *
     * <p>Exists for the one wrong answer that is not a typo. A word starting with {@code @} means the
     * author declared it in {@code Params} and it was never substituted: params are NUMBERS resolved
     * per cast, names are TEXT written into the document before it compiles, and a word decided at
     * compile has to be the second kind. Spelled out here because the failure that follows is a bad
     * one to debug from the outside — the verb refuses to emit, so the ability keeps working minus
     * that one instruction, and nothing about the behaviour points at a misfiled declaration.
     *
     * @param kind what the word names, lower case, for the sentence "is not a {kind}"
     */
    public static String badWord(@Nullable String authored, String kind, String... accepted)
    {
        StringBuilder message = new StringBuilder("'").append(authored).append("' is not a ").append(kind);
        if (authored != null && authored.startsWith("@"))
        {
            message.append(" — it reads like a param that was never substituted. A ").append(kind)
                .append(" is decided at COMPILE, so declare '").append(authored, 1, authored.length())
                .append("' under \"Names\" rather than \"Params\"");
        }
        message.append("; write ");
        for (int i = 0; i < accepted.length; i++)
        {
            if (i > 0) message.append(i == accepted.length - 1 ? " or " : ", ");
            message.append('"').append(accepted[i]).append('"');
        }
        return message.toString();
    }
    // ======================== VERB BODIES ========================
    /**
     * Whether a verb's body is its single primary field written directly — {@code { "Windup": 0.5 }}
     * rather than {@code { "Windup": { "Time": 0.5 } }}.
     *
     * <p>A STRING counts, and that is the whole point: {@code { "Windup": "0.5 * @Haste" }} is the
     * same authored shape as the number, and treating only the number as a scalar would silently drop
     * every formula written in the short form.
     */
    public static boolean isScalar(@Nullable BsonValue body) {
        return body != null && (body.isNumber() || body.isString());
    }

    /** A verb's primary field, whether written as a bare scalar or under its name. */
    @Nullable
    public static BsonValue primary(@Nullable BsonValue body, String field) {
        return isScalar(body) ? body : get(asDoc(body), field);
    }

    // ======================== CONTAINERS ========================
    @Nullable
    public static BsonDocument doc(@Nullable BsonDocument parent, String key)
    {
        BsonValue value = get(parent, key);
        return value != null && value.isDocument() ? value.asDocument() : null;
    }

    @Nullable
    public static BsonDocument asDoc(@Nullable BsonValue value) {
        return value != null && value.isDocument() ? value.asDocument() : null;
    }

    public static BsonDocument docOrEmpty(@Nullable BsonDocument parent, String key)
    {
        BsonDocument found = doc(parent, key);
        return found != null ? found : EMPTY_DOC;
    }

    /**
     * The grammar accepts a bare value wherever a list is legal — {@code "Do": { … }} as shorthand
     * for a one-entry list — so every list read funnels through here.
     */
    public static List<BsonValue> list(@Nullable BsonDocument parent, String key)
    {
        BsonValue value = get(parent, key);
        if (value == null || value.isNull()) return Collections.emptyList();
        if (value.isArray()) return value.asArray().getValues();
        return List.of(value);
    }

    public static List<BsonValue> asList(@Nullable BsonValue value)
    {
        if (value == null || value.isNull()) return Collections.emptyList();
        if (value.isArray()) return value.asArray().getValues();
        return List.of(value);
    }

    public static List<String> strings(@Nullable BsonDocument parent, String key)
    {
        BsonValue value = get(parent, key);
        if (value == null || value.isNull()) return Collections.emptyList();

        List<String> out = new ArrayList<>();
        if (value.isString())
        {
            out.add(value.asString().getValue());
            return out;
        }
        if (!value.isArray()) return out;
        for (BsonValue element : value.asArray())
        {
            if (element.isString()) out.add(element.asString().getValue());
        }
        return out;
    }

    // ======================== TAGS ========================
    //
    // Gen-4 authors tags as a flat list of dotted paths — ["arcane.output.lapse"] — where the path
    // is what the engine's "Key": ["Value"] composite used to be, and nests further than the one
    // level a composite could. Declarations expand every prefix; filters do not. See Tags.

    /** The dotted tag paths under a key: an array, or a bare string as a one-entry list. */
    public static List<String> tagPaths(@Nullable BsonDocument parent, String key) {
        return strings(parent, key);
    }

    /**
     * Whether a key holds the RETIRED {@code {"Key": ["Value"]}} tag map rather than a path list.
     *
     * <p>Worth its own check because the two shapes fail differently. An unmigrated map does not
     * throw and does not mis-tag: {@link #strings} simply reads nothing out of a document, so the
     * ability compiles with no tags at all and then quietly fits no bar, answers no gate and is
     * missed by every filter — a bug that surfaces as "why is this technique not in my loadout"
     * hours later. Every tag site tests this first and reports it as a link error instead.
     */
    public static boolean isLegacyTagMap(@Nullable BsonDocument parent, String key)
    {
        BsonValue value = get(parent, key);
        return value != null && value.isDocument();
    }

    /**
     * Reads a native-style tag block — {@code { "Ability": [ "Technique" ], "Family": "Limitless" }}
     * — into the shape {@code Tags.ofTagMap} takes.
     *
     * <p>A bare string is accepted wherever a list is, by the same rule as everywhere else in the
     * grammar. Keys are kept verbatim: the tag table is global and shared with every asset in the
     * game, so nothing here may normalise a spelling.
     */
    public static Map<String, String[]> tagMap(@Nullable BsonDocument authored)
    {
        if (authored == null || authored.isEmpty()) return Collections.emptyMap();

        Map<String, String[]> out = new LinkedHashMap<>();
        for (Map.Entry<String, BsonValue> entry : authored.entrySet())
        {
            if (isComment(entry.getKey())) continue;

            List<String> values = new ArrayList<>();
            for (BsonValue value : asList(entry.getValue()))
            {
                if (value.isString() && !value.asString().getValue().isEmpty())
                    values.add(value.asString().getValue());
            }
            if (!values.isEmpty()) out.put(entry.getKey(), values.toArray(new String[0]));
        }
        return out;
    }

    /** Deep copy. */
    public static BsonValue copy(BsonValue value)
    {
        if (value.isDocument())
        {
            BsonDocument out = new BsonDocument();
            for (Map.Entry<String, BsonValue> entry : value.asDocument().entrySet())
                out.put(entry.getKey(), copy(entry.getValue()));
            return out;
        }
        if (value.isArray())
        {
            BsonArray out = new BsonArray();
            for (BsonValue element : value.asArray()) out.add(copy(element));
            return out;
        }
        return value;
    }

    /**
     * The marker that splices a list into the inherited one instead of replacing it.
     *
     * <p>Reserved in any authored key of an ability, construct or marker document, wherever a
     * {@code Parent} merge can reach — which is everywhere, since a document with no parent is merged
     * against an empty one so the two behave the same.
     */
    public static final char SPLICE = '+';

    /**
     * Child-wins deep merge — the semantics {@code "Parent"} asset inheritance needs.
     *
     * <p>Objects merge key by key. Everything else, arrays included, is replaced wholesale, because
     * replacement is the only default that stays predictable: a child that rewrites its
     * {@code Execute} means the instructions it wrote and not those instructions grafted into
     * somebody else's, and an author who cannot see the parent's list has no way to reason about
     * where an implicit append would land.
     *
     * <h2>Splicing, for when the child means "as well as"</h2>
     * A key spelled with a {@link #SPLICE} concatenates instead — {@code "Key+"} after the inherited
     * list, {@code "+Key"} before it:
     *
     * <pre>{@code
     * // Parent: "OnLevelUp": [ { "Do": [ { "Notify": … } ] } ]
     * "OnLevelUp+": [ { "At": 5, "Do": [ … ] } ]     // the shared notify, then this
     * "+Execute":   [ { "PlaySound": … } ]           // this, then everything the parent runs
     * }</pre>
     *
     * <p>Both directions, because for an ordered list — an {@code Execute}, a {@code Do} — "run mine
     * first" and "run mine after" are genuinely different intents, and an author forced to pick one
     * would have to restate the parent's whole list to get the other.
     *
     * <p>Plain keys are applied BEFORE spliced ones, so "replace the inherited list, then add these"
     * means the same thing whichever order the two were written in — the alternative is behaviour
     * that depends on JSON key order, which nothing else in this pipeline does.
     *
     * <p>A splice whose two sides are both objects deep-merges rather than concatenating: that is the
     * only reading of "add onto this object" that means anything, and it makes {@code "Leveling+"}
     * behave as {@code "Leveling"} rather than silently producing an array the compiler will reject.
     * A scalar on either side counts as a one-element list, the same rule every list-or-one authored
     * position in the grammar already follows.
     */
    public static BsonDocument merge(BsonDocument parent, BsonDocument child)
    {
        BsonDocument out = copy(parent).asDocument();
        boolean spliced = false;

        for (Map.Entry<String, BsonValue> entry : child.entrySet())
        {
            if (isSplice(entry.getKey()))
            {
                spliced = true;
                continue;
            }

            BsonValue existing = out.get(entry.getKey());
            if (existing != null && existing.isDocument() && entry.getValue().isDocument())
                out.put(entry.getKey(), merge(existing.asDocument(), entry.getValue().asDocument()));
            else
                out.put(entry.getKey(), copy(entry.getValue()));
        }
        if (!spliced) return out;

        for (Map.Entry<String, BsonValue> entry : child.entrySet())
        {
            String key = entry.getKey();
            if (!isSplice(key)) continue;

            boolean prepend = key.charAt(0) == SPLICE;
            String plain = prepend ? key.substring(1) : key.substring(0, key.length() - 1);
            if (plain.isEmpty()) continue;

            BsonValue inherited = out.get(plain);
            BsonValue added = entry.getValue();
            if (inherited != null && inherited.isDocument() && added.isDocument())
            {
                out.put(plain, merge(inherited.asDocument(), added.asDocument()));
                continue;
            }

            BsonArray joined = splice(inherited, added, prepend);
            // "As well as these", where there are none of these and no list to add them to. The key
            // stays ABSENT rather than appearing as an empty list: a splice says what to add, never
            // that the key exists, and an author who means "an empty list here" writes the plain key.
            //
            // Not pedantry — "Execute" is spliceable, and an empty splice of it onto an ability that
            // declares only Moves used to introduce a top-level Execute, which is move 0. That is how
            // a mod written to change nothing renumbered every move its target had.
            if (joined.isEmpty() && inherited == null) continue;
            out.put(plain, joined);
        }
        return out;
    }

    /** Whether a key asks to be spliced. A bare {@code "+"} is neither form and is left alone. */
    private static boolean isSplice(@Nullable String key)
    {
        int length = key == null ? 0 : key.length();
        return length > 1 && (key.charAt(0) == SPLICE || key.charAt(length - 1) == SPLICE);
    }

    /** The two lists end to end, in the order the marker's position asks for. */
    private static BsonArray splice(@Nullable BsonValue inherited, BsonValue added, boolean prepend)
    {
        BsonArray out = new BsonArray();
        for (BsonValue value : asList(prepend ? added : inherited))
            out.add(copy(value));
        for (BsonValue value : asList(prepend ? inherited : added))
            out.add(copy(value));
        return out;
    }
}
