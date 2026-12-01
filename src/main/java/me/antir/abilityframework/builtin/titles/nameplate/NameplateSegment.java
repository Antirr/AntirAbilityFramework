package me.antir.abilityframework.builtin.titles.nameplate;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * One run of nameplate text sharing a single colour and style.
 *
 * <p>Segments are the unit the {@link NameplateService} composes and a
 * {@link NameplateRenderer} draws. Splitting on colour/style change (rather than on
 * contributor) is what lets a single contributor emit multiple coloured sections —
 * e.g. a gradient title, or a grade whose bracket is grey and whose name is red.
 *
 * @param text   the literal characters to draw; never {@code null}, may be empty
 * @param color  {@code #RRGGBB} (uppercase, canonicalised by {@link #of}), or {@code null}
 *               to inherit the renderer's default colour
 * @param bold   whether this run is bold
 * @param italic whether this run is italic
 */
public record NameplateSegment(@Nonnull String text, @Nullable String color, boolean bold, boolean italic)
{
    /** Sentinel returned by {@link #rgb()} when the segment carries no explicit colour. */
    public static final int NO_COLOR = -1;

    /** An uncoloured, unstyled segment. */
    @Nonnull
    public static NameplateSegment of(@Nonnull String text) {
        return new NameplateSegment(text, null, false, false);
    }

    /** A segment in the given colour, which may be any form {@link #canonicalizeHex} accepts. */
    @Nonnull
    public static NameplateSegment of(@Nonnull String text, @Nullable String color) {
        return new NameplateSegment(text, canonicalizeHex(color), false, false);
    }

    /**
     * Canonical constructor — normalises {@code color} so every segment in the pipeline
     * carries the same {@code #RRGGBB} form regardless of how the source asset spelled it.
     */
    public NameplateSegment
    {
        color = canonicalizeHex(color);
    }

    /** This segment's colour as a packed {@code 0xRRGGBB} int, or {@link #NO_COLOR} if it has none. */
    public int rgb()
    {
        if (color == null) return NO_COLOR;
        return Integer.parseInt(color.substring(1), 16);
    }

    /** This segment's colour as packed {@code 0xRRGGBB}, falling back to {@code fallback} when unset. */
    public int rgbOr(int fallback)
    {
        int rgb = rgb();
        return rgb == NO_COLOR ? fallback : rgb;
    }

    /** Returns a copy of this segment with {@code text} replaced, keeping colour and style. */
    @Nonnull
    public NameplateSegment withText(@Nonnull String text) {
        return new NameplateSegment(text, color, bold, italic);
    }

    /** Returns a copy of this segment with {@code color} replaced, keeping text and style. */
    @Nonnull
    public NameplateSegment withColor(@Nullable String color) {
        return new NameplateSegment(text, color, bold, italic);
    }

    public boolean isEmpty() {
        return text.isEmpty();
    }

    /**
     * Normalises a colour to {@code #RRGGBB} uppercase, accepting {@code #RRGGBB}, bare
     * {@code RRGGBB}, the shorthand {@code #RGB} / {@code RGB}, and the name of an engine
     * {@code NameColor} preset ({@code LegendaryGold}, see {@link NameplateColors#preset}).
     * Returns {@code null} for {@code null}, blank, or malformed input so a bad asset value
     * degrades to "no colour" rather than throwing during nameplate composition.
     */
    @Nullable
    public static String canonicalizeHex(@Nullable String color)
    {
        if (color == null) return null;

        String hex = color.trim();
        if (hex.startsWith("#")) hex = hex.substring(1);
        if (hex.isEmpty()) return null;

        // No preset name is valid hex, so trying presets first cannot shadow a real hex value.
        if (!color.trim().startsWith("#"))
        {
            String preset = NameplateColors.preset(hex);
            if (preset != null) return preset;
        }

        // Expand #RGB shorthand by doubling each nibble: "f0a" -> "ff00aa".
        if (hex.length() == 3)
        {
            StringBuilder expanded = new StringBuilder(6);
            for (int i = 0; i < 3; i++)
            {
                char c = hex.charAt(i);
                expanded.append(c).append(c);
            }
            hex = expanded.toString();
        }

        if (hex.length() != 6) return null;
        for (int i = 0; i < 6; i++)
        {
            if (Character.digit(hex.charAt(i), 16) < 0) return null;
        }

        return "#" + hex.toUpperCase(java.util.Locale.ROOT);
    }

    /** Formats a packed {@code 0xRRGGBB} int as {@code #RRGGBB}. */
    @Nonnull
    public static String toHex(int rgb) {
        return String.format("#%06X", rgb & 0xFFFFFF);
    }
}
