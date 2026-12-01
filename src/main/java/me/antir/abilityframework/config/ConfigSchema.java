package me.antir.abilityframework.config;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.builder.BuilderField;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.codec.codecs.array.DoubleArrayCodec;
import com.hypixel.hytale.codec.codecs.array.FloatArrayCodec;
import com.hypixel.hytale.codec.codecs.array.IntArrayCodec;
import com.hypixel.hytale.codec.codecs.array.LongArrayCodec;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Derives an editable form description straight from a config's {@link BuilderCodec}.
 *
 * <p>Every knob in a config file is already declared once, with its key, its type and its
 * documentation, in the codec that decodes it. This reads that declaration back out, so the in-game
 * editor can never drift from the file format: adding a
 * {@code .append(new KeyedCodec<>(...)).documentation(...)} line to any config class makes the field
 * appear in the menu with its help text, with no UI change at all.
 *
 * <p>This is deliberately NOT {@code CodecSchema} from the ability data layer. That one describes
 * {@code Type}-keyed polymorphic nodes and classifies a plain nested {@link BuilderCodec} as an
 * opaque object; a config is the opposite shape, a tree of plain nested codecs with no polymorphism
 * at all, so nested codecs are exactly what this has to recognise, as {@link Kind#SECTION}.
 */
public final class ConfigSchema
{
    private ConfigSchema() { }

    /** How a field is presented and parsed. */
    public enum Kind
    {
        /** Free text. */
        STRING,
        /** True/false toggle. */
        BOOLEAN,
        /** Whole number. */
        INT,
        /** Whole number (64-bit). */
        LONG,
        /** Decimal. */
        FLOAT,
        /** Decimal (64-bit). */
        DOUBLE,
        /** One of a fixed set: dropdown. */
        ENUM,
        /** {@code float[]} / {@code double[]} / {@code int[]} / {@code long[]}: comma-separated. */
        NUMBER_ARRAY,
        /** {@code String[]}: comma-separated. */
        STRING_ARRAY,
        /** A nested config object: its own page. */
        SECTION,
        /** Anything else (maps, lists of objects): edited as raw JSON. */
        JSON;

        public boolean isNumeric()
        {
            return this == INT || this == LONG || this == FLOAT || this == DOUBLE;
        }

        /** Short human label shown next to the field name. */
        @Nonnull
        public String human()
        {
            return switch (this)
            {
                case STRING -> "text";
                case BOOLEAN -> "on/off";
                case INT, LONG -> "whole number";
                case FLOAT, DOUBLE -> "number";
                case ENUM -> "choice";
                case NUMBER_ARRAY -> "number list";
                case STRING_ARRAY -> "text list";
                case SECTION -> "section";
                case JSON -> "json";
            };
        }
    }

    /**
     * One editable key. {@code section} is the nested codec when {@link #kind()} is {@link Kind#SECTION},
     * and {@code enumValues} the allowed values when it is {@link Kind#ENUM}; both are {@code null}
     * otherwise.
     */
    public record Field(@Nonnull String key, @Nonnull Kind kind, @Nullable List<String> enumValues,
                        @Nullable String documentation, @Nullable BuilderCodec<?> section)
    {
        /** Field name as shown in the menu: {@code GradeDefenceByRank} reads as "Grade Defence By Rank". */
        @Nonnull
        public String displayName() {
            return ConfigText.pretty(key);
        }
    }

    /** Derivation is pure and a codec is a singleton, so the walk is done once per codec. */
    private static final ConcurrentHashMap<BuilderCodec<?>, List<Field>> CACHE = new ConcurrentHashMap<>();

    /**
     * The fixed set of values {@code field} accepts inside the section at {@code path}, or
     * {@code null} when it is free-form.
     *
     * <p>A real {@link Kind#ENUM} answers from its own codec; a string-backed one answers from the
     * source's own choice table, which is keyed by dotted path.
     */
    @Nullable
    public static List<String> choicesFor(@Nonnull ConfigSource<?> source, @Nonnull String path,
                                          @Nonnull Field field)
    {
        if (field.kind() == Kind.ENUM) return field.enumValues();
        if (field.kind() != Kind.STRING) return null;
        return source.choicesFor(path.isEmpty() ? field.key() : path + "." + field.key());
    }

    /** Every field of {@code codec} in declaration order, parents shadowed like the codec itself. */
    @Nonnull
    public static List<Field> fieldsOf(@Nonnull BuilderCodec<?> codec) {
        return CACHE.computeIfAbsent(codec, ConfigSchema::derive);
    }

    /** The nested sections of {@code codec}, in declaration order. */
    @Nonnull
    public static List<Field> sectionsOf(@Nonnull BuilderCodec<?> codec)
    {
        List<Field> out = new ArrayList<>();
        for (Field field : fieldsOf(codec))
            if (field.kind() == Kind.SECTION) out.add(field);
        return out;
    }

    /** The directly editable (non-section) fields of {@code codec}, in declaration order. */
    @Nonnull
    public static List<Field> leafFieldsOf(@Nonnull BuilderCodec<?> codec)
    {
        List<Field> out = new ArrayList<>();
        for (Field field : fieldsOf(codec))
            if (field.kind() != Kind.SECTION) out.add(field);
        return out;
    }

    /**
     * Walks a dotted path ({@code "Posture"}, {@code "NpcThreat.Profiles"}) from a root codec down to
     * the nested codec it names.
     *
     * @return the codec at {@code path}, or {@code null} if any segment is not a section
     */
    @Nullable
    public static BuilderCodec<?> resolve(@Nonnull BuilderCodec<?> root, @Nonnull String path)
    {
        BuilderCodec<?> current = root;
        if (path.isEmpty()) return current;

        for (String segment : path.split("\\."))
        {
            BuilderCodec<?> next = null;
            for (Field field : fieldsOf(current))
                if (field.kind() == Kind.SECTION && field.key().equals(segment)) next = field.section();
            if (next == null) return null;
            current = next;
        }
        return current;
    }

    /**
     * The documentation written where a section is HELD, which is where its author said what it is for.
     *
     * <p>The nested codec's own documentation is the fallback: a config class is usually documented at
     * the line that appends it to its parent, not on the class.
     */
    @Nonnull
    public static String sectionDocumentation(@Nonnull BuilderCodec<?> root, @Nonnull String path)
    {
        BuilderCodec<?> codec = resolve(root, path);
        if (codec == null || path.isEmpty()) return "";

        String parent = path.contains(".") ? path.substring(0, path.lastIndexOf('.')) : "";
        String key = path.contains(".") ? path.substring(path.lastIndexOf('.') + 1) : path;
        BuilderCodec<?> parentCodec = resolve(root, parent);
        if (parentCodec != null)
            for (Field field : sectionsOf(parentCodec))
                if (field.key().equals(key) && field.documentation() != null) return field.documentation();

        String own = codec.getDocumentation();
        return own != null ? own : "";
    }

    @Nonnull
    private static List<Field> derive(@Nonnull BuilderCodec<?> codec)
    {
        List<Field> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (BuilderCodec<?> c = codec; c != null; c = c.getParent()) collect(c, out, seen);
        return List.copyOf(out);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void collect(@Nonnull BuilderCodec<?> codec, @Nonnull List<Field> out,
                                @Nonnull Set<String> seen)
    {
        Map<String, ? extends List<? extends BuilderField<?, ?>>> entries =
                (Map<String, ? extends List<? extends BuilderField<?, ?>>>) codec.getEntries();

        for (Map.Entry<String, ? extends List<? extends BuilderField<?, ?>>> entry : entries.entrySet())
        {
            String key = entry.getKey();
            if (key.isEmpty() || key.charAt(0) == '$') continue;   // editor-injected keys are not config
            if (!seen.add(key)) continue;                          // a child field shadows the parent's

            List<? extends BuilderField<?, ?>> fields = entry.getValue();
            if (fields == null || fields.isEmpty()) continue;
            BuilderField<?, ?> field = fields.get(fields.size() - 1); // newest version wins, as BuilderCodec does

            KeyedCodec child = field.getCodec();
            Codec<?> childCodec = child.getChildCodec();

            Kind kind;
            List<String> enumValues = null;
            BuilderCodec<?> section = null;

            if (childCodec instanceof BuilderCodec<?> nested)
            {
                kind = Kind.SECTION;
                section = nested;
            }
            else if (childCodec instanceof EnumCodec<?> enumCodec)
            {
                kind = Kind.ENUM;
                enumValues = List.of(enumCodec.getEnumKeys());
            }
            else if (childCodec instanceof FloatArrayCodec || childCodec instanceof DoubleArrayCodec
                    || childCodec instanceof IntArrayCodec || childCodec instanceof LongArrayCodec)
            {
                kind = Kind.NUMBER_ARRAY;
            }
            else if (childCodec instanceof ArrayCodec<?> array)
            {
                kind = array.getChildCodec() == Codec.STRING ? Kind.STRING_ARRAY : Kind.JSON;
            }
            else kind = classifyPrimitive(childCodec);

            out.add(new Field(key, kind, enumValues, field.getDocumentation(), section));
        }
    }

    @Nonnull
    private static Kind classifyPrimitive(@Nonnull Codec<?> codec)
    {
        if (codec == Codec.STRING) return Kind.STRING;
        if (codec == Codec.BOOLEAN || codec == Codec.NULLABLE_BOOLEAN) return Kind.BOOLEAN;
        if (codec == Codec.FLOAT) return Kind.FLOAT;
        if (codec == Codec.DOUBLE) return Kind.DOUBLE;
        if (codec == Codec.INTEGER || codec == Codec.SHORT || codec == Codec.BYTE) return Kind.INT;
        if (codec == Codec.LONG) return Kind.LONG;
        return Kind.JSON;
    }
}
