package me.antir.abilityframework.config;

import com.hypixel.hytale.server.core.permissions.PermissionsModule;
import org.bson.BsonArray;
import org.bson.BsonBoolean;
import org.bson.BsonDocument;
import org.bson.BsonDouble;
import org.bson.BsonInt32;
import org.bson.BsonInt64;
import org.bson.BsonString;
import org.bson.BsonValue;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Reads and writes a registered config from the menu.
 *
 * <p>The whole edit cycle runs through the config's own codec, never through its setters: the live
 * instance is ENCODED to a {@link BsonDocument}, the menu edits keys in that document, and the result
 * is DECODED back into the same instance by {@link ConfigSource#applyAndSave(BsonDocument, UUID)}. That is
 * what makes an edit take effect immediately, with no restart and without swapping a reference
 * anything might have cached.
 *
 * <p>Everything here is about the DOCUMENT: walking to a section, comparing against defaults, and
 * turning a stored value into the text a box shows and back again. The write itself belongs to the
 * source, which is the only thing that knows where the file is.
 */
public final class ConfigEditing
{
    private ConfigEditing() { }

    /**
     * Permission a source requires unless it names its own.
     *
     * <p>Registered against the {@code hytale:Admin} group, so anyone opped with {@code /op} holds it
     * already. A config file is server-wide, so editing one is an operator act however small the value.
     */
    public static final String DEFAULT_PERMISSION = "aaf.config.edit";

    private static final String ADMIN_GROUP = "hytale:Admin";

    /** Registers a permission node against the admin group. Call once from a plugin's {@code setup()}. */
    public static void registerPermission(@Nonnull String permission)
    {
        PermissionsModule.registerPermission(permission, ADMIN_GROUP);
        PermissionsModule module = PermissionsModule.get();
        if (module != null) module.refreshVirtualGroups();
    }

    /** Whether {@code uuid} may open and change this source. */
    public static boolean canEdit(@Nonnull UUID uuid, @Nonnull ConfigSource<?> source)
    {
        PermissionsModule module = PermissionsModule.get();
        return module != null && module.hasPermission(uuid, source.permission());
    }

    /** Whether {@code uuid} may edit anything at all: what the hub asks before it draws a tile. */
    public static boolean canEditAnything(@Nonnull UUID uuid)
    {
        for (ConfigSource<?> source : ConfigSources.all())
            if (canEdit(uuid, source)) return true;
        return false;
    }

    // ======================== READING ========================
    /**
     * Walks {@code root} down a dotted section path, creating empty documents for missing segments so a
     * section the config file has never written to is still editable.
     */
    @Nonnull
    public static BsonDocument section(@Nonnull BsonDocument root, @Nonnull String path)
    {
        BsonDocument current = root;
        if (path.isEmpty()) return current;

        for (String segment : path.split("\\."))
        {
            BsonValue child = current.get(segment);
            if (child == null || !child.isDocument())
            {
                BsonDocument created = new BsonDocument();
                current.put(segment, created);
                current = created;
            }
            else current = child.asDocument();
        }
        return current;
    }

    // ======================== DEFAULT COMPARISON ========================
    /**
     * Whether {@code key} still holds the value the code declares as its default.
     *
     * <p>Both documents come out of the SAME codec, so a value that was never edited encodes
     * identically on both sides and compares equal, including the float-widened doubles that no
     * textual comparison would have matched. That is why this compares BSON rather than the display
     * strings the rows show.
     */
    public static boolean isDefault(@Nonnull BsonDocument current, @Nonnull BsonDocument fresh,
                                    @Nonnull String key)
    {
        BsonValue mine = current.get(key);
        BsonValue theirs = fresh.get(key);
        if (mine == null || mine.isNull()) return theirs == null || theirs.isNull();
        return mine.equals(theirs);
    }

    /**
     * How many leaf values under {@code current} differ from {@code fresh}, recursing into nested
     * sections.
     *
     * <p>Recursive on purpose: the hub shows one tile per section, and "3 changed" on a tile has to
     * account for a value edited two levels down. Otherwise the one screen that could point an
     * operator at where they have been reads clean for everything but the shallowest edit.
     */
    public static int changedCount(@Nullable BsonValue current, @Nullable BsonValue fresh)
    {
        if (current == null || current.isNull()) return fresh == null || fresh.isNull() ? 0 : 1;
        if (!current.isDocument() || fresh == null || !fresh.isDocument())
            return current.equals(fresh) ? 0 : 1;

        BsonDocument mine = current.asDocument();
        BsonDocument theirs = fresh.asDocument();

        int changed = 0;
        for (Map.Entry<String, BsonValue> entry : mine.entrySet())
            changed += changedCount(entry.getValue(), theirs.get(entry.getKey()));
        // Keys the defaults declare and the live config dropped are edits too.
        for (String key : theirs.keySet())
            if (!mine.containsKey(key)) changed++;
        return changed;
    }

    /** How many of a codec's OWN leaf fields differ from their defaults, ignoring its sections. */
    public static int leafChanges(@Nonnull com.hypixel.hytale.codec.builder.BuilderCodec<?> codec,
                                  @Nonnull BsonDocument current, @Nonnull BsonDocument defaults)
    {
        int changed = 0;
        for (ConfigSchema.Field field : ConfigSchema.leafFieldsOf(codec))
            if (!isDefault(current, defaults, field.key())) changed++;
        return changed;
    }

    // ======================== VALUE <-> TEXT ========================
    /** Renders a stored value as the text the menu shows in its input box. */
    @Nonnull
    public static String display(@Nullable BsonValue value, @Nonnull ConfigSchema.Kind kind)
    {
        if (value == null || value.isNull()) return "";
        return switch (kind)
        {
            case STRING, ENUM -> value.isString() ? value.asString().getValue() : json(value);
            case BOOLEAN -> value.isBoolean() ? String.valueOf(value.asBoolean().getValue()) : json(value);
            case INT, LONG, FLOAT, DOUBLE -> value.isNumber() ? number(value.asNumber().doubleValue()) : json(value);
            case NUMBER_ARRAY, STRING_ARRAY -> joinArray(value);
            case SECTION, JSON -> json(value);
        };
    }

    /**
     * Parses menu text back into the value the codec expects.
     *
     * @return the parsed value, or {@code null} when the box was left empty (the key is then dropped,
     *         which makes the config fall back to its coded default)
     * @throws IllegalArgumentException with a player-facing message when the text is not valid
     */
    @Nullable
    public static BsonValue parse(@Nonnull String text, @Nonnull ConfigSchema.Kind kind)
    {
        String trimmed = text.trim();
        if (trimmed.isEmpty()) return null;

        return switch (kind)
        {
            case STRING, ENUM -> new BsonString(trimmed);
            case BOOLEAN -> new BsonBoolean(parseBoolean(trimmed));
            case INT -> new BsonInt32((int) parseWhole(trimmed));
            case LONG -> new BsonInt64(parseWhole(trimmed));
            case FLOAT, DOUBLE -> new BsonDouble(parseNumber(trimmed));
            case NUMBER_ARRAY -> numberArray(trimmed);
            case STRING_ARRAY -> stringArray(trimmed);
            case SECTION, JSON -> parseJson(trimmed);
        };
    }

    private static boolean parseBoolean(@Nonnull String text)
    {
        if (text.equalsIgnoreCase("true")) return true;
        if (text.equalsIgnoreCase("false")) return false;
        throw new IllegalArgumentException("expected true or false");
    }

    private static double parseNumber(@Nonnull String text)
    {
        try
        {
            return Double.parseDouble(text);
        }
        catch (NumberFormatException e)
        {
            throw new IllegalArgumentException("'" + text + "' is not a number");
        }
    }

    private static long parseWhole(@Nonnull String text)
    {
        try
        {
            return Long.parseLong(text);
        }
        catch (NumberFormatException e)
        {
            throw new IllegalArgumentException("'" + text + "' is not a whole number");
        }
    }

    @Nonnull
    private static BsonArray numberArray(@Nonnull String text)
    {
        BsonArray array = new BsonArray();
        for (String part : splitList(text)) array.add(new BsonDouble(parseNumber(part)));
        return array;
    }

    @Nonnull
    private static BsonArray stringArray(@Nonnull String text)
    {
        BsonArray array = new BsonArray();
        for (String part : splitList(text)) array.add(new BsonString(part));
        return array;
    }

    @Nonnull
    private static List<String> splitList(@Nonnull String text)
    {
        // Accept the bracketed form too, so a value pasted straight out of the JSON file works.
        String body = text;
        if (body.startsWith("[") && body.endsWith("]")) body = body.substring(1, body.length() - 1);

        List<String> out = new ArrayList<>();
        for (String part : body.split(","))
        {
            String value = part.trim();
            if (!value.isEmpty()) out.add(value);
        }
        return out;
    }

    /** Parses one raw JSON value (object, array or scalar) by wrapping it in a document the driver reads. */
    @Nonnull
    private static BsonValue parseJson(@Nonnull String text)
    {
        try
        {
            BsonValue parsed = BsonDocument.parse("{\"v\": " + text + "}").get("v");
            if (parsed == null) throw new IllegalArgumentException("empty JSON value");
            return parsed;
        }
        catch (IllegalArgumentException e)
        {
            throw e;
        }
        catch (RuntimeException e)
        {
            throw new IllegalArgumentException("not valid JSON: " + e.getMessage());
        }
    }

    /** Renders any value as JSON text (the raw-edit form for maps and lists of objects). */
    @Nonnull
    public static String json(@Nonnull BsonValue value)
    {
        if (value.isDocument()) return value.asDocument().toJson();

        String wrapped = new BsonDocument("v", value).toJson();
        int start = wrapped.indexOf(':');
        int end = wrapped.lastIndexOf('}');
        return start >= 0 && end > start ? wrapped.substring(start + 1, end).trim() : wrapped;
    }

    @Nonnull
    private static String joinArray(@Nonnull BsonValue value)
    {
        if (!value.isArray()) return json(value);

        StringBuilder sb = new StringBuilder();
        for (BsonValue element : value.asArray())
        {
            if (sb.length() > 0) sb.append(", ");
            if (element.isNumber()) sb.append(number(element.asNumber().doubleValue()));
            else if (element.isString()) sb.append(element.asString().getValue());
            else sb.append(json(element));
        }
        return sb.toString();
    }

    /**
     * Formats a stored number for display. Floats are widened to double on the way into BSON, so 0.3f
     * comes back as 0.30000001192092896: when the double is exactly a widened float, it is printed as
     * that float instead, which is the number the author actually wrote.
     */
    @Nonnull
    public static String number(double value)
    {
        if (value == Math.rint(value) && !Double.isInfinite(value) && Math.abs(value) < 1e15)
            return String.valueOf((long) value);
        if ((double) (float) value == value) return String.valueOf((float) value);
        return String.valueOf(value);
    }

    // ======================== WRITING ========================
    /**
     * Applies edited values to one section of one source and persists the result.
     *
     * @param path  dotted section path ({@code ""} for the root's own fields)
     * @param edits field key to raw menu text
     * @param operator who to tell if the file write fails afterwards
     * @return {@code null} on success, or a player-facing error message (nothing is applied on error)
     */
    @Nullable
    public static String applyAndSave(@Nonnull ConfigSource<?> source, @Nonnull String path,
                                      @Nonnull Map<String, String> edits, @Nullable UUID operator)
    {
        com.hypixel.hytale.codec.builder.BuilderCodec<?> sectionCodec =
                ConfigSchema.resolve(source.codec(), path);
        if (sectionCodec == null) return "Unknown config section '" + path + "'.";

        BsonDocument root = source.snapshot();
        if (root == null) return "The " + source.displayName() + " config is not loaded yet.";
        BsonDocument target = section(root, path);

        for (ConfigSchema.Field field : ConfigSchema.leafFieldsOf(sectionCodec))
        {
            String text = edits.get(field.key());
            if (text == null) continue; // not rendered on this page: leave whatever the config already has

            try
            {
                BsonValue parsed = parse(text, field.kind());
                if (parsed != null) target.put(field.key(), parsed);
                else target.remove(field.key());
            }
            catch (IllegalArgumentException e)
            {
                return field.displayName() + ": " + e.getMessage();
            }
        }

        return source.applyAndSave(root, operator);
    }

    /**
     * Puts an ENTIRE source back to what its code declares, in one write.
     *
     * <p>Deliberately the whole document rather than a walk over the sections: a key the file holds
     * that no codec declares any more would survive a per-section reset, because nothing enumerates
     * it, and would quietly stay in the file. Decoding a pristine default document is the only reset
     * that leaves nothing behind.
     */
    @Nullable
    public static String restoreAllDefaults(@Nonnull ConfigSource<?> source, @Nullable UUID operator) {
        return source.applyAndSave(source.defaults(), operator);
    }
}
