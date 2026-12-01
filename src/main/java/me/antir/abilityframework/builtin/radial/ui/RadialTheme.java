package me.antir.abilityframework.builtin.radial.ui;

import javax.annotation.Nonnull;

/**
 * The wheel's palette, in one place a consuming mod can swap.
 *
 * <h2>Eight digits, always</h2>
 * Every colour here is {@code #rrggbbaa}. The markup spelling {@code #rrggbb(0.5)} is valid in a
 * {@code .ui} file but NOT over the command channel, where it DISCONNECTS the client outright —
 * which is why runtime colours live in this class rather than being written inline at each of the
 * dozen sites that need one.
 *
 * <h2>Tints are far apart on purpose</h2>
 * All four button states of a wedge carry the same mask and differ only in colour, so hovering
 * lights the whole wedge on the CLIENT with no server round trip. That only reads as a response if
 * the hover tint is obviously different: a highlight that merely nudges the colour is
 * indistinguishable from no highlight at all on a dark background.
 */
public class RadialTheme
{
    /** The stock palette. Swap {@link #active} for a themed instance to restyle every wheel. */
    public static final RadialTheme DEFAULT = new RadialTheme();

    private static RadialTheme active = DEFAULT;

    @Nonnull
    public static RadialTheme get() {
        return active;
    }

    public static void set(@Nonnull RadialTheme theme) {
        active = theme;
    }

    // ======================== WEDGES ========================
    public String wedgeDefault = "#2f3b52e6";
    public String wedgeHover = "#6f8fc4ff";
    public String wedgePressed = "#8fabdcff";
    public String wedgeActive = "#7a6330f2";
    public String wedgeActiveHover = "#a98a45ff";
    /** Read-only wedges are recessed and do not light up, because clicking them does nothing. */
    public String wedgeReadonly = "#191f2bd2";
    /** The dark wash a spent cooldown drags across its wedge. */
    public String wedgeCooldown = "#04070cc4";
    /** Red wash over a wedge the player cannot currently use. */
    public String wedgeBlocked = "#d0342c52";

    // ======================== RIMS & CAPTIONS ========================
    public String rimDefault = "#8296b3ff";
    public String rimActive = "#ffd694ff";
    public String rimReadonly = "#3f4a5aff";
    public String labelDefault = "#d6e0ecff";
    public String labelActive = "#ccb588ff";
    public String labelReadonly = "#8d99adff";
    public String costAffordable = "#ccb588ff";
    public String costBlocked = "#e0655aff";

    /** The wedge's resting tint, which is also its pressed tint when it takes no clicks. */
    @Nonnull
    public String wedgeBase(boolean interactive, boolean active)
    {
        if (!interactive) return wedgeReadonly;
        return active ? wedgeActive : wedgeDefault;
    }

    @Nonnull
    public String wedgeHovered(boolean interactive, boolean active)
    {
        if (!interactive) return wedgeReadonly;
        return active ? wedgeActiveHover : wedgeHover;
    }

    /**
     * An active slice keeps its gold family when pressed; flashing it blue would read as the
     * selection having moved off it for an instant.
     */
    @Nonnull
    public String wedgeDown(boolean interactive, boolean active)
    {
        if (!interactive) return wedgeReadonly;
        return active ? wedgeActiveHover : wedgePressed;
    }

    @Nonnull
    public String rim(boolean interactive, boolean active)
    {
        if (!interactive) return rimReadonly;
        return active ? rimActive : rimDefault;
    }

    @Nonnull
    public String label(boolean interactive, boolean active)
    {
        if (!interactive) return labelReadonly;
        return active ? labelActive : labelDefault;
    }
}
