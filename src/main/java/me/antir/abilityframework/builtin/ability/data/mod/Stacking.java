package me.antir.abilityframework.builtin.ability.data.mod;

import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonArray;
import org.bson.BsonDocument;
import org.bson.BsonDouble;
import org.bson.BsonString;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * A mod's {@code Stacking} block: how many stacks one entity may hold, and what that does to the
 * numbers in its patch.
 *
 * <pre>{@code
 * "Stacking": { "Max": 5, "Numerals": "Roman", "Values": { "Bonus": { "First": 5, "Step": 1 } } },
 * "Patch":    { "Params": { "Damage": "12 + %Bonus%" } }      // 12 + 5, 12 + 11, 12 + 18, ...
 * }</pre>
 *
 * <ul>
 * <li>Stack count is part of the variant compile key, so tokens are substituted into the patch before
 *     the merge; nothing downstream knows about stacks.</li>
 * <li>{@code %Stacks%} is the count; {@code %Name%} is a value under {@code Values}. A token that is a
 *     whole string becomes a number; inside a longer string it is spliced as text.</li>
 * <li>A token naming nothing is a load error. Comment keys and object keys are never substituted.</li>
 * <li>{@code "Stacking": 5} is shorthand for a bare {@code Max}.</li>
 * </ul>
 */
public final class Stacking
{
    public static final Stacking NONE = new Stacking(1, Numerals.None, Map.of());

    /** How a stack count is written after a display name. */
    public enum Numerals
    {
        /** {@code Empowered Strikes III}; the default when Max is above 1. */
        Roman,
        Arabic,
        None
    }

    private static final Pattern TOKEN = Pattern.compile("%([A-Za-z_][A-Za-z0-9_]*)%");

    /** The count itself, always available. */
    public static final String STACKS = "Stacks";

    private final int max;
    private final Numerals numerals;
    private final Map<String, Scale> values;

    private Stacking(int max, Numerals numerals, Map<String, Scale> values)
    {
        this.max = max;
        this.numerals = numerals;
        this.values = values;
    }

    // ======================== AUTHORING ========================
    /** Reads the {@code Stacking} block; absent means {@link #NONE}. */
    public static Stacking compile(@Nullable BsonValue authored, List<String> errors)
    {
        BsonDocument config = Bson.asDoc(authored);
        if (config == null)
        {
            if (authored != null && authored.isNumber())
            {
                int only = ceiling(authored.asNumber().intValue(), errors);
                return only == 1 ? NONE : new Stacking(only, Numerals.Roman, Map.of());
            }
            if (authored != null && !authored.isNull())
            {
                errors.add("Stacking: is a count, or a block of { Max, Numerals, Values }");
            }
            return NONE;
        }

        int max = ceiling(Bson.i(config, "Max", 1), errors);

        Numerals numerals = Bson.has(config, "Numerals")
            ? Bson.enumOf(Numerals.class, config, "Numerals")
            : (max > 1 ? Numerals.Roman : Numerals.None);
        if (numerals == null)
        {
            errors.add("Stacking.Numerals: '" + Bson.str(config, "Numerals", "")
                + "' is not one of Roman, Arabic, None");
            numerals = Numerals.Roman;
        }

        BsonDocument declared = Bson.doc(config, "Values");
        Map<String, Scale> values = new LinkedHashMap<>();
        if (declared != null)
        {
            for (Map.Entry<String, BsonValue> entry : declared.entrySet())
            {
                if (Bson.isComment(entry.getKey())) continue;
                if (STACKS.equals(entry.getKey()))
                {
                    errors.add("Stacking.Values: '" + STACKS + "' is the count itself and cannot be redeclared");
                    continue;
                }

                Scale scale = Scale.compile(entry.getKey(), entry.getValue(), errors);
                if (scale != null) values.put(entry.getKey(), scale);
            }
        }

        if (!values.isEmpty() && max == 1)
        {
            errors.add("Stacking: declares " + values.size() + " scaled value"
                + (values.size() == 1 ? "" : "s") + " but Max is 1, so nothing will ever scale."
                + " Raise Max, or drop the Values block");
        }
        return max == 1 && values.isEmpty() ? NONE : new Stacking(max, numerals, values);
    }

    private static int ceiling(int authored, List<String> errors)
    {
        if (authored < 1)
        {
            errors.add("Stacking.Max: " + authored + " is not a number of stacks; a mod holds at least one");
            return 1;
        }
        if (authored > ModStack.MAX_STACKS)
        {
            errors.add("Stacking.Max: " + authored + " is more stacks than one entity can hold;"
                + " clamped to " + ModStack.MAX_STACKS);
            return ModStack.MAX_STACKS;
        }
        return authored;
    }

    /**
     * Reports every token in a patch that names nothing declared. Run at load; a failure refuses the
     * mod (otherwise the stray {@code %} surfaces as a formula error on the target ability).
     *
     * @return whether every token names something
     */
    public boolean validate(@Nullable BsonValue patch, List<String> errors)
    {
        List<String> unknown = new ArrayList<>();
        collectUnknown(patch, unknown);
        for (String name : unknown)
        {
            errors.add("Patch: '%" + name + "%' names no stacking value. Declare it under"
                + " Stacking.Values, or use %" + STACKS + "% for the count itself"
                + (this.values.isEmpty() ? "" : " (declared: " + String.join(", ", this.values.keySet()) + ")"));
        }
        return unknown.isEmpty();
    }

    private void collectUnknown(@Nullable BsonValue value, List<String> out)
    {
        // Comments are never substituted, so tokens in them need not resolve.
        anyMatch(value, true, key -> false, text ->
        {
            Matcher matcher = TOKEN.matcher(text);
            while (matcher.find())
            {
                String name = matcher.group(1);
                if (STACKS.equals(name) || this.values.containsKey(name) || out.contains(name)) continue;
                out.add(name);
            }
            return false;
        });
    }

    /** Whether a document mentions any token (outside comments); lets a mod skip expansion. */
    public static boolean isTemplated(@Nullable BsonValue value) {
        return anyMatch(value, true, key -> false, text -> TOKEN.matcher(text).find());
    }

    /**
     * Walks documents and arrays depth first, true at the first key or string a test accepts.
     * Comment keys (and what they hold) are skipped when {@code skipComments} is set.
     */
    static boolean anyMatch(@Nullable BsonValue value, boolean skipComments, Predicate<String> key, Predicate<String> text)
    {
        if (value == null) return false;
        if (value.isString()) return text.test(value.asString().getValue());
        if (value.isDocument())
        {
            for (Map.Entry<String, BsonValue> entry : value.asDocument().entrySet())
            {
                if (skipComments && Bson.isComment(entry.getKey())) continue;
                if (key.test(entry.getKey()) || anyMatch(entry.getValue(), skipComments, key, text)) return true;
            }
            return false;
        }
        if (value.isArray())
        {
            for (BsonValue entry : value.asArray())
            {
                if (anyMatch(entry, skipComments, key, text)) return true;
            }
        }
        return false;
    }

    // ======================== READING ========================
    public int max() {
        return this.max;
    }

    public boolean isEmpty() {
        return this.max == 1 && this.values.isEmpty();
    }

    /** The names declared under {@code Values}, in file order. */
    public Iterable<String> names() {
        return this.values.keySet();
    }

    /** What a named value is worth at a stack count; 0 for a name nothing declared. */
    public float value(@Nullable String name, int stacks)
    {
        if (STACKS.equals(name)) return Math.max(0, stacks);

        Scale scale = name == null ? null : this.values.get(name);
        return scale != null ? scale.at(stacks) : 0.0f;
    }

    /** Granted stacks clamped to {@code 0..max}. */
    public int clamp(int stacks) {
        return stacks < 1 ? 0 : Math.min(stacks, this.max);
    }

    // ======================== SUBSTITUTING ========================
    /**
     * A copy of the patch (the original is shared by every variant) with every token replaced by its
     * worth at this count. Keys are never substituted: they are identities (moves, params).
     */
    public BsonDocument expand(BsonDocument patch, int stacks) {
        return substitute(patch, stacks).asDocument();
    }

    private BsonValue substitute(BsonValue value, int stacks)
    {
        if (value.isString()) return substituteText(value.asString().getValue(), stacks);
        if (value.isDocument())
        {
            BsonDocument out = new BsonDocument();
            for (Map.Entry<String, BsonValue> entry : value.asDocument().entrySet())
            {
                // Comments copy through verbatim.
                out.put(entry.getKey(), Bson.isComment(entry.getKey())
                    ? Bson.copy(entry.getValue())
                    : substitute(entry.getValue(), stacks));
            }
            return out;
        }
        if (value.isArray())
        {
            BsonArray out = new BsonArray();
            for (BsonValue entry : value.asArray())
                out.add(substitute(entry, stacks));
            return out;
        }
        return Bson.copy(value);
    }

    /** One string; a token standing alone becomes a number. */
    private BsonValue substituteText(String text, int stacks)
    {
        Matcher matcher = TOKEN.matcher(text);
        if (!matcher.find()) return new BsonString(text);

        if (matcher.start() == 0 && matcher.end() == text.length())
            return new BsonDouble(value(matcher.group(1), stacks));

        StringBuilder out = new StringBuilder();
        int at = 0;
        do
        {
            out.append(text, at, matcher.start()).append(format(value(matcher.group(1), stacks)));
            at = matcher.end();
        }
        while (matcher.find());
        return new BsonString(out.append(text, at, text.length()).toString());
    }

    /** A number as an author would write it: no trailing zeros, whole numbers without {@code .0}. */
    static String format(float value)
    {
        if (value == Math.rint(value) && Math.abs(value) < 1.0e9f) return Long.toString((long) value);

        String text = String.format(Locale.ROOT, "%.6f", value);
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == '0') end--;
        if (end > 0 && text.charAt(end - 1) == '.') end--;
        return text.substring(0, end);
    }

    // ======================== DISPLAY ========================
    /** What goes after a display name at this count: {@code " III"}, {@code " 12"}, or nothing (always at 1). */
    public String suffix(int stacks)
    {
        if (stacks <= 1 || this.numerals == Numerals.None) return "";
        return this.numerals == Numerals.Arabic ? " " + stacks : " " + roman(stacks);
    }

    private static final int[] ROMAN_VALUES = { 1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1 };
    private static final String[] ROMAN_SYMBOLS =
        { "M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I" };

    /** Subtractive notation for 1..3999; digits otherwise. */
    public static String roman(int value)
    {
        if (value < 1 || value > 3999) return Integer.toString(value);

        StringBuilder out = new StringBuilder(15);
        int left = value;
        for (int i = 0; i < ROMAN_VALUES.length; i++)
        {
            while (left >= ROMAN_VALUES[i])
            {
                out.append(ROMAN_SYMBOLS[i]);
                left -= ROMAN_VALUES[i];
            }
        }
        return out.toString();
    }

    @Override
    public String toString()
    {
        if (isEmpty()) return "no stacking";

        StringBuilder out = new StringBuilder("max ").append(this.max);
        if (!this.values.isEmpty()) out.append(", values ").append(this.values.keySet());
        return out.toString();
    }

    // ======================== ONE SCALED VALUE ========================
    /**
     * How one number grows with the count. The value is a running total unless {@code Each}.
     *
     * <pre>{@code
     * "Bonus": 5                                        // 5, 10, 15, 20
     * "Bonus": [ 5, 11, 18 ]                            // totals written out; the last entry extends
     * "Bonus": { "First": 5, "Step": 1 }                // shares 5, 6, 7, totals 5, 11, 18
     * "Bonus": { "First": 10, "Factor": 0.5 }           // diminishing: 10, 15, 17.5
     * "Bonus": { "First": 5, "Step": 1, "Each": true }  // this stack's share only: 5, 6, 7
     * "Bonus": { "First": 5, "Min": 0, "Max": 16, "Round": "Down" }   // clamp, then round
     * }</pre>
     */
    public static final class Scale
    {
        private final float first;
        private final float step;
        private final float factor;
        private final boolean each;

        private final float min;
        private final float max;
        private final Rounding rounding;

        /** Written-out totals, or null for a curve. */
        @Nullable
        private final float[] table;

        private enum Rounding { None, Nearest, Down, Up }

        private Scale(float first, float step, float factor, boolean each, float min, float max,
                      Rounding rounding, @Nullable float[] table)
        {
            this.first = first;
            this.step = step;
            this.factor = factor;
            this.each = each;
            this.min = min;
            this.max = max;
            this.rounding = rounding;
            this.table = table;
        }

        @Nullable
        static Scale compile(String name, @Nullable BsonValue authored, List<String> errors)
        {
            if (authored == null || authored.isNull())
            {
                errors.add("Stacking.Values." + name + ": names nothing");
                return null;
            }

            if (authored.isNumber())
            {
                float per = (float) authored.asNumber().doubleValue();
                return new Scale(per, 0.0f, 1.0f, false, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY,
                    Rounding.None, null);
            }

            if (authored.isArray())
            {
                BsonArray written = authored.asArray();
                if (written.isEmpty())
                {
                    errors.add("Stacking.Values." + name
                        + ": is an empty table, so it is worth nothing at every count");
                    return null;
                }

                float[] table = new float[written.size()];
                for (int i = 0; i < table.length; i++)
                    table[i] = Bson.asFloat(written.get(i), 0.0f);
                return new Scale(0.0f, 0.0f, 1.0f, false, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY,
                    Rounding.None, table);
            }

            BsonDocument config = Bson.asDoc(authored);
            if (config == null)
            {
                errors.add("Stacking.Values." + name + ": is a number, a table of them, or"
                    + " { First, Step, Factor, Each, Min, Max, Round }");
                return null;
            }

            float first = Bson.f(config, "First", 0.0f);
            float step = Bson.f(config, "Step", 0.0f);
            float factor = Bson.f(config, "Factor", 1.0f);
            if (first == 0.0f && step == 0.0f)
            {
                errors.add("Stacking.Values." + name + ": declares neither a First nor a Step,"
                    + " so it is worth nothing at every count");
                return null;
            }

            Rounding rounding = rounding(name, Bson.get(config, "Round"), errors);
            return new Scale(first, step, factor, Bson.bool(config, "Each", false),
                Bson.f(config, "Min", Float.NEGATIVE_INFINITY),
                Bson.f(config, "Max", Float.POSITIVE_INFINITY), rounding, null);
        }

        private static Rounding rounding(String name, @Nullable BsonValue authored, List<String> errors)
        {
            if (authored == null || authored.isNull()) return Rounding.None;
            if (authored.isBoolean()) return authored.asBoolean().getValue() ? Rounding.Nearest : Rounding.None;

            String spelling = Bson.asString(authored);
            if (spelling == null) return Rounding.None;
            if (spelling.equalsIgnoreCase("Nearest") || spelling.equalsIgnoreCase("Round")) return Rounding.Nearest;
            if (spelling.equalsIgnoreCase("Down") || spelling.equalsIgnoreCase("Floor")) return Rounding.Down;
            if (spelling.equalsIgnoreCase("Up") || spelling.equalsIgnoreCase("Ceil")) return Rounding.Up;

            errors.add("Stacking.Values." + name + ".Round: '" + spelling
                + "' is not one of true, Nearest, Down, Up");
            return Rounding.None;
        }

        /** What this is worth at a count; 0 at zero stacks. */
        float at(int stacks)
        {
            if (stacks < 1) return 0.0f;

            float raw;
            if (this.table != null) raw = this.table[Math.min(stacks, this.table.length) - 1];
            else if (this.each) raw = share(stacks);
            else
            {
                // Summed (step and factor together have no closed form), in double to avoid drift.
                double total = 0.0;
                for (int k = 1; k <= stacks; k++)
                    total += share(k);
                raw = (float) total;
            }

            float clamped = Math.max(this.min, Math.min(this.max, raw));
            return switch (this.rounding)
            {
                case Nearest -> Math.round(clamped);
                case Down -> (float) Math.floor(clamped);
                case Up -> (float) Math.ceil(clamped);
                case None -> clamped;
            };
        }

        private float share(int k)
        {
            float linear = this.first + this.step * (k - 1);
            return this.factor == 1.0f ? linear : linear * (float) Math.pow(this.factor, k - 1);
        }
    }
}
