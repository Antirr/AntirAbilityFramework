package me.antir.abilityframework.config.ui;

/**
 * The colours the config views write from Java.
 *
 * <p>Only the ones that carry MEANING live here: a value at its default, one moved off it, one edited
 * and not yet saved, a refusal. Those cannot sit in the markup, because the element they tint is the
 * same element in all four states and only the server knows which state it is in. Everything purely
 * decorative stays in each skin's own {@code .ui} file, which is what lets two hosts look different
 * while agreeing on what a colour MEANS.
 *
 * <p>Eight digits throughout: a colour written from Java carries its own alpha.
 */
public final class ConfigPalette
{
    private ConfigPalette() { }

    /** Nothing to report: a default value, an idle counter. */
    public static final String DIM = "#6e7da1ff";
    /** Ordinary body text. */
    public static final String MUTED = "#96a9beff";
    /** The one row of a list that is currently open. */
    public static final String SELECTED = "#ffffffff";
    /** Edited, not yet saved. */
    public static final String PENDING = "#ffc46aff";
    /** Saved, but no longer what the code declares. */
    public static final String ACCENT = "#ccb588ff";
    /** A save landed. */
    public static final String OK = "#88ddaaff";
    /** A save was refused. */
    public static final String ERROR = "#ff8866ff";

    public static final String TOGGLE_ON = "#88ddaaff";
    public static final String TOGGLE_OFF = "#7d8ea8ff";

    public static final String TRANSPARENT = "#00000000";

    /** Alternating row fills: a long list of settings stops being scannable without them. */
    public static final String ROW_EVEN = "#0d1723ff";
    public static final String ROW_ODD = "#111c2aff";
}
