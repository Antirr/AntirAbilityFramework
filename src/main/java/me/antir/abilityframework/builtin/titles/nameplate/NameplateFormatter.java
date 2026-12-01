package me.antir.abilityframework.builtin.titles.nameplate;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Parses colour markup into {@link NameplateSegment}s.
 *
 * <p>Accepts two syntaxes, mixed freely in the same string, so asset authors can use whichever
 * reads better in a given JSON file:
 *
 * <h2>MiniMessage-style</h2>
 * <ul>
 *   <li>{@code <#RRGGBB>}, {@code <color:#RRGGBB>}, {@code <c:#RRGGBB>}</li>
 *   <li>Named colours — {@code <red>}, {@code <gold>}, {@code <dark_aqua>}, …</li>
 *   <li>The engine's {@code NameColor} presets — {@code <LegendaryGold>}, {@code <kweebec_green>},
 *       {@code <azure>}, … (case and underscores ignored). Where a preset shares a name with a
 *       MiniMessage colour ({@code red}), the MiniMessage colour wins so existing assets keep
 *       rendering as authored.</li>
 *   <li>{@code <bold>}/{@code <b>}, {@code <italic>}/{@code <i>}, {@code <reset>}</li>
 *   <li>Closing tags {@code </red>}, {@code </bold>} … restore the enclosing style</li>
 *   <li>{@code <gradient:#RRGGBB:#RRGGBB[:#RRGGBB…]>text</gradient>} — interpolated per character</li>
 * </ul>
 *
 * <h2>Legacy codes</h2>
 * <ul>
 *   <li>{@code &0}–{@code &9}, {@code &a}–{@code &f} (and the {@code §} equivalents)</li>
 *   <li>{@code &#RRGGBB} and the expanded {@code &x&R&R&G&G&B&B}</li>
 *   <li>{@code &l} bold, {@code &o} italic, {@code &r} reset</li>
 * </ul>
 *
 * <p>Anything that does not parse as markup is emitted as literal text — an unknown
 * {@code <tag>} renders as those characters rather than vanishing, so a typo in an asset is
 * visible instead of silently eating the label.
 *
 * <p><b>Not supported:</b> obfuscate ({@code &k}), strikethrough ({@code &m}) and underline
 * ({@code &n}) are consumed and discarded — {@link NameplateSegment} models only colour, bold
 * and italic, which is what the renderers can actually draw.
 */
public final class NameplateFormatter
{
    /** Legacy {@code &0}–{@code &f} codes, matching the palette Hytale plugins interop on. */
    private static final Map<Character, String> LEGACY_COLORS = Map.ofEntries(
            Map.entry('0', "#000000"), Map.entry('1', "#0000AA"), Map.entry('2', "#00AA00"),
            Map.entry('3', "#00AAAA"), Map.entry('4', "#AA0000"), Map.entry('5', "#AA00AA"),
            Map.entry('6', "#FFAA00"), Map.entry('7', "#AAAAAA"), Map.entry('8', "#555555"),
            Map.entry('9', "#5555FF"), Map.entry('a', "#55FF55"), Map.entry('b', "#55FFFF"),
            Map.entry('c', "#FF5555"), Map.entry('d', "#FF55FF"), Map.entry('e', "#FFFF55"),
            Map.entry('f', "#FFFFFF"));

    /** MiniMessage named colours, mapped onto the same palette as the legacy codes. */
    private static final Map<String, String> NAMED_COLORS = Map.ofEntries(
            Map.entry("black", "#000000"), Map.entry("dark_blue", "#0000AA"),
            Map.entry("dark_green", "#00AA00"), Map.entry("dark_aqua", "#00AAAA"),
            Map.entry("dark_red", "#AA0000"), Map.entry("dark_purple", "#AA00AA"),
            Map.entry("gold", "#FFAA00"), Map.entry("gray", "#AAAAAA"),
            Map.entry("grey", "#AAAAAA"), Map.entry("dark_gray", "#555555"),
            Map.entry("dark_grey", "#555555"), Map.entry("blue", "#5555FF"),
            Map.entry("green", "#55FF55"), Map.entry("aqua", "#55FFFF"),
            Map.entry("cyan", "#55FFFF"), Map.entry("red", "#FF5555"),
            Map.entry("light_purple", "#FF55FF"), Map.entry("pink", "#FF55FF"),
            Map.entry("magenta", "#FF55FF"), Map.entry("yellow", "#FFFF55"),
            Map.entry("white", "#FFFFFF"));

    private NameplateFormatter() {}

    /**
     * Resolves a lowercased colour name: MiniMessage names first, then the engine's presets.
     * Deliberately not {@link NameplateSegment#canonicalizeHex}, which also takes bare hex and
     * would turn a literal {@code <add>} or {@code <bad>} into a colour tag.
     */
    @Nullable
    private static String namedColor(@Nonnull String name)
    {
        String color = NAMED_COLORS.get(name);
        return color != null ? color : NameplateColors.preset(name);
    }

    // ======================== PUBLIC API ========================
    /**
     * Parses {@code input} into coloured segments. Never throws: malformed markup degrades to
     * literal text, because a bad asset string must not blank out an entity's nameplate.
     */
    @Nonnull
    public static NameplateText parse(@Nullable String input)
    {
        if (input == null || input.isEmpty()) return NameplateText.empty();

        List<NameplateSegment> out = new ArrayList<>();
        Deque<Style> stack = new ArrayDeque<>();
        StringBuilder buffer = new StringBuilder(input.length());
        Style style = Style.DEFAULT;

        int i = 0;
        int length = input.length();
        while (i < length)
        {
            char c = input.charAt(i);

            if ((c == '&' || c == '§') && i + 1 < length)
            {
                LegacyToken token = readLegacy(input, i);
                if (token != null)
                {
                    style = flushInto(out, buffer, style, token.apply(style));
                    i += token.consumed();
                    continue;
                }
            }

            if (c == '<')
            {
                int close = input.indexOf('>', i + 1);
                if (close > i + 1)
                {
                    String tag = input.substring(i + 1, close);

                    if (tag.regionMatches(true, 0, "gradient:", 0, 9))
                    {
                        int end = findGradientClose(input, close + 1);
                        if (end >= 0)
                        {
                            String inner = input.substring(close + 1, end);
                            flushInto(out, buffer, style, style);
                            appendGradient(out, tag.substring(9), inner, style);
                            i = end + "</gradient>".length();
                            continue;
                        }
                    }

                    Style next = applyTag(tag, style, stack);
                    if (next != null)
                    {
                        style = flushInto(out, buffer, style, next);
                        i = close + 1;
                        continue;
                    }
                }
            }

            buffer.append(c);
            i++;
        }

        flushInto(out, buffer, style, style);
        return new NameplateText(out).compact();
    }

    /** Parses {@code input} and returns it with all colour and style removed. */
    @Nonnull
    public static String strip(@Nullable String input)
    {
        if (input == null || input.isEmpty()) return "";
        return parse(input).plain();
    }

    /** True if {@code input} contains anything this formatter would treat as markup. */
    public static boolean hasMarkup(@Nullable String input)
    {
        if (input == null || input.isEmpty()) return false;
        return !strip(input).equals(input);
    }

    // ======================== LEGACY CODES ========================
    /**
     * Reads a legacy code at {@code i}, or {@code null} if the marker is not followed by one
     * (in which case the caller emits the {@code &} literally).
     */
    @Nullable
    private static LegacyToken readLegacy(@Nonnull String input, int i)
    {
        int length = input.length();
        char next = input.charAt(i + 1);

        // &#RRGGBB
        if (next == '#' && i + 8 <= length)
        {
            String hex = safeSubstring(input, i + 2, i + 8);
            String color = NameplateSegment.canonicalizeHex(hex);
            if (color != null) return new LegacyToken(8, style -> style.withColor(color));
        }

        // &x&R&R&G&G&B&B — six marker/digit pairs after the 'x'.
        if ((next == 'x' || next == 'X') && i + 14 <= length)
        {
            StringBuilder hex = new StringBuilder(6);
            boolean valid = true;
            for (int j = i + 2; j < i + 14; j += 2)
            {
                char marker = input.charAt(j);
                if (marker != '&' && marker != '§') { valid = false; break; }
                char digit = input.charAt(j + 1);
                if (Character.digit(digit, 16) < 0) { valid = false; break; }
                hex.append(digit);
            }
            if (valid)
            {
                String color = NameplateSegment.canonicalizeHex(hex.toString());
                if (color != null) return new LegacyToken(14, style -> style.withColor(color));
            }
        }

        char code = Character.toLowerCase(next);

        String legacy = LEGACY_COLORS.get(code);
        if (legacy != null) return new LegacyToken(2, style -> style.withColor(legacy));

        return switch (code)
        {
            case 'l' -> new LegacyToken(2, style -> style.withBold(true));
            case 'o' -> new LegacyToken(2, style -> style.withItalic(true));
            case 'r' -> new LegacyToken(2, style -> Style.DEFAULT);
            // Consumed but unmodelled — see the class note on unsupported styles.
            case 'k', 'm', 'n' -> new LegacyToken(2, style -> style);
            default -> null;
        };
    }

    // ======================== MINIMESSAGE TAGS ========================
    /**
     * Applies a MiniMessage tag, returning the new style, or {@code null} if {@code tag} is not
     * one we recognise so the caller can emit it literally.
     */
    @Nullable
    private static Style applyTag(@Nonnull String tag, @Nonnull Style style, @Nonnull Deque<Style> stack)
    {
        if (tag.isEmpty()) return null;

        if (tag.charAt(0) == '/')
        {
            // Closing tag: restore whatever was in effect before the matching open.
            return stack.isEmpty() ? Style.DEFAULT : stack.pop();
        }

        String name = tag.toLowerCase(Locale.ROOT);
        if (name.startsWith("color:")) name = name.substring(6);
        else if (name.startsWith("c:")) name = name.substring(2);

        if (name.equals("reset"))
        {
            stack.clear();
            return Style.DEFAULT;
        }

        Style next = switch (name)
        {
            case "bold", "b" -> style.withBold(true);
            case "italic", "i", "em" -> style.withItalic(true);
            default -> null;
        };

        if (next == null)
        {
            String color = name.startsWith("#")
                    ? NameplateSegment.canonicalizeHex(name)
                    : namedColor(name);
            if (color == null) return null;
            next = style.withColor(color);
        }

        stack.push(style);
        return next;
    }

    /**
     * Finds the {@code </gradient>} matching an open tag whose body starts at {@code from},
     * skipping nested gradients. Returns {@code -1} when unterminated, which makes the caller
     * treat the open tag as literal text.
     */
    private static int findGradientClose(@Nonnull String input, int from)
    {
        int depth = 0;
        int i = from;
        while (i < input.length())
        {
            if (input.startsWith("</gradient>", i))
            {
                if (depth == 0) return i;
                depth--;
                i += "</gradient>".length();
                continue;
            }
            if (input.startsWith("<gradient:", i))
            {
                depth++;
                i += "<gradient:".length();
                continue;
            }
            i++;
        }
        return -1;
    }

    /**
     * Emits {@code inner} one character per segment, interpolating through the colour stops in
     * {@code spec} (a {@code :}-separated list). Inner markup is stripped first — a gradient
     * owns the colour of every character it covers, so nested colours would be discarded anyway.
     */
    private static void appendGradient(@Nonnull List<NameplateSegment> out, @Nonnull String spec,
                                       @Nonnull String inner, @Nonnull Style style)
    {
        String text = strip(inner);
        if (text.isEmpty()) return;

        List<Integer> stops = new ArrayList<>();
        for (String part : spec.split(":"))
        {
            String color = part.startsWith("#")
                    ? NameplateSegment.canonicalizeHex(part)
                    : namedColor(part.toLowerCase(Locale.ROOT));
            if (color != null) stops.add(Integer.parseInt(color.substring(1), 16));
        }

        if (stops.isEmpty())
        {
            out.add(new NameplateSegment(text, style.color(), style.bold(), style.italic()));
            return;
        }
        if (stops.size() == 1)
        {
            out.add(new NameplateSegment(text, NameplateSegment.toHex(stops.get(0)), style.bold(), style.italic()));
            return;
        }

        int count = text.length();
        for (int i = 0; i < count; i++)
        {
            // Position along the whole ramp, then within the pair of stops bracketing it.
            float t = count == 1 ? 0f : (float)i / (count - 1);
            float scaled = t * (stops.size() - 1);
            int index = Math.min((int)scaled, stops.size() - 2);
            float local = scaled - index;

            int rgb = lerpRgb(stops.get(index), stops.get(index + 1), local);
            out.add(new NameplateSegment(String.valueOf(text.charAt(i)), NameplateSegment.toHex(rgb),
                    style.bold(), style.italic()));
        }
    }

    // ======================== HELPERS ========================
    /** Linearly interpolates two packed {@code 0xRRGGBB} colours per channel. */
    private static int lerpRgb(int from, int to, float t)
    {
        int r = Math.round(((from >> 16) & 0xFF) + (((to >> 16) & 0xFF) - ((from >> 16) & 0xFF)) * t);
        int g = Math.round(((from >> 8) & 0xFF) + (((to >> 8) & 0xFF) - ((from >> 8) & 0xFF)) * t);
        int b = Math.round((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * t);
        return (r << 16) | (g << 8) | b;
    }

    /**
     * Emits whatever has accumulated in {@code buffer} under the outgoing {@code style}, clears
     * the buffer, and returns {@code next} so callers can assign the new style in one step.
     */
    @Nonnull
    private static Style flushInto(@Nonnull List<NameplateSegment> out, @Nonnull StringBuilder buffer,
                                   @Nonnull Style style, @Nonnull Style next)
    {
        if (buffer.length() > 0)
        {
            out.add(new NameplateSegment(buffer.toString(), style.color(), style.bold(), style.italic()));
            buffer.setLength(0);
        }
        return next;
    }

    @Nonnull
    private static String safeSubstring(@Nonnull String input, int start, int end)
    {
        if (start >= input.length()) return "";
        return input.substring(start, Math.min(end, input.length()));
    }

    /** A parsed legacy code: how many characters it occupies, and how it mutates the style. */
    private record LegacyToken(int consumed, @Nonnull java.util.function.UnaryOperator<Style> mutator)
    {
        @Nonnull
        Style apply(@Nonnull Style style) {
            return mutator.apply(style);
        }
    }

    /** Immutable style state carried through the parse. */
    private record Style(@Nullable String color, boolean bold, boolean italic)
    {
        static final Style DEFAULT = new Style(null, false, false);

        @Nonnull
        Style withColor(@Nullable String color) {
            return new Style(color, bold, italic);
        }

        @Nonnull
        Style withBold(boolean bold) {
            return new Style(color, bold, italic);
        }

        @Nonnull
        Style withItalic(boolean italic) {
            return new Style(color, bold, italic);
        }
    }
}
