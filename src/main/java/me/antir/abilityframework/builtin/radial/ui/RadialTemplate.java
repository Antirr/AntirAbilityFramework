package me.antir.abilityframework.builtin.radial.ui;

/**
 * The contract between this package and {@code Common/UI/Custom/Radial/AntirRadialMenu.ui}: the
 * template's path, and every element selector the page can write.
 *
 * <p>This is the ONLY class that knows what the template calls its elements. Rename
 * {@code #RadialSlotBadge} in the markup and this file is the single place that has to follow;
 * before, the names were spelled out at a dozen sites inside the renderer, so the markup and the
 * code could drift with nothing to catch it.
 *
 * <h2>Why the selectors are a table and not concatenation</h2>
 * The wheel this replaces composed them inline — {@code "#RadialSlotIcon" + slot + ".Anchor"} — at
 * roughly ten sites per slice. With {@value RadialFrame#TOTAL_SLOTS} slots that is around 270
 * string builds per rebuild, all producing the same small set of constants over and over and all of
 * them garbage before the frame finished. There are a fixed number of slots and a fixed set of
 * properties, so the whole cross product is 300-odd strings that can simply exist. Interning would
 * not have helped: the selectors are computed rather than literal, so each rebuild would allocate
 * fresh char arrays however many equal strings already existed.
 *
 * <p>Not a registry — nothing registers here and nothing is looked up by key at runtime. The wheel
 * registry is {@link me.antir.abilityframework.builtin.radial.RadialRegistry}, which is where a
 * consumer puts a named menu that ability JSON can open.
 */
public final class RadialTemplate
{
    /** Appended once when the page opens; every selector below addresses something inside it. */
    public static final String PATH = "Radial/AntirRadialMenu.ui";

    private static final int SLOTS = RadialFrame.TOTAL_SLOTS;

    // ---- per-slot containers and content ----
    public static final String[] SLOT_ANCHOR = new String[SLOTS];
    public static final String[] SLOT_VISIBLE = new String[SLOTS];
    public static final String[] ICON_ANCHOR = new String[SLOTS];
    public static final String[] ICON_VISIBLE = new String[SLOTS];
    public static final String[] ICON_BACKGROUND = new String[SLOTS];
    public static final String[] LABEL_ANCHOR = new String[SLOTS];
    public static final String[] LABEL_VISIBLE = new String[SLOTS];
    public static final String[] LABEL_TEXT = new String[SLOTS];
    public static final String[] LABEL_COLOR = new String[SLOTS];
    public static final String[] BADGE_ANCHOR = new String[SLOTS];
    public static final String[] BADGE_VISIBLE = new String[SLOTS];
    public static final String[] BADGE_TEXT = new String[SLOTS];

    // ---- per-slot wedge layers ----
    public static final String[] BUTTON = new String[SLOTS];
    public static final String[] BUTTON_DEFAULT = new String[SLOTS];
    public static final String[] BUTTON_HOVERED = new String[SLOTS];
    public static final String[] BUTTON_PRESSED = new String[SLOTS];
    public static final String[] BUTTON_DISABLED = new String[SLOTS];
    public static final String[] RIM_BACKGROUND = new String[SLOTS];
    public static final String[] COOLDOWN_VISIBLE = new String[SLOTS];
    public static final String[] COOLDOWN_BAR = new String[SLOTS];
    public static final String[] COOLDOWN_VALUE = new String[SLOTS];
    public static final String[] ERROR_VISIBLE = new String[SLOTS];
    public static final String[] ERROR_BACKGROUND = new String[SLOTS];

    // ---- the hub ----
    public static final String TITLE_TEXT = "#RadialTitle.Text";
    public static final String BACK_VISIBLE = "#RadialBackButton.Visible";
    public static final String HOVER_NAME = "#RadialHoverName.Text";
    public static final String HOVER_DESC = "#RadialHoverDesc.Text";
    public static final String HOVER_COST = "#RadialHoverCost.Text";
    public static final String HOVER_COST_COLOR = "#RadialHoverCost.Style.TextColor";
    public static final String PAGER_VISIBLE = "#RadialPager.Visible";
    public static final String PAGE_LABEL = "#RadialPageLabel.Text";

    public static final String BACK_BUTTON = "#RadialBackButton";
    public static final String CANCEL_BUTTON = "#RadialCancelButton";
    public static final String PREV_BUTTON = "#RadialPrevButton";
    public static final String NEXT_BUTTON = "#RadialNextButton";

    private RadialTemplate() {}

    static
    {
        for (int slot = 0; slot < SLOTS; slot++)
        {
            String n = Integer.toString(slot);
            String root = "#RadialSlot" + n;
            String icon = "#RadialSlotIcon" + n;
            String label = "#RadialSlotLabel" + n;
            String badge = "#RadialSlotBadge" + n;
            String button = "#RadialSlotButton" + n;
            String rim = "#RadialSlotRim" + n;
            String cooldown = "#RadialSlotCooldown" + n;
            String error = "#RadialSlotError" + n;

            SLOT_ANCHOR[slot] = root + ".Anchor";
            SLOT_VISIBLE[slot] = root + ".Visible";
            ICON_ANCHOR[slot] = icon + ".Anchor";
            ICON_VISIBLE[slot] = icon + ".Visible";
            ICON_BACKGROUND[slot] = icon + ".Background";
            LABEL_ANCHOR[slot] = label + ".Anchor";
            LABEL_VISIBLE[slot] = label + ".Visible";
            LABEL_TEXT[slot] = label + ".Text";
            LABEL_COLOR[slot] = label + ".Style.TextColor";
            BADGE_ANCHOR[slot] = badge + ".Anchor";
            BADGE_VISIBLE[slot] = badge + ".Visible";
            BADGE_TEXT[slot] = badge + ".Text";

            BUTTON[slot] = button;
            BUTTON_DEFAULT[slot] = button + ".Style.Default.Background";
            BUTTON_HOVERED[slot] = button + ".Style.Hovered.Background";
            BUTTON_PRESSED[slot] = button + ".Style.Pressed.Background";
            BUTTON_DISABLED[slot] = button + ".Style.Disabled.Background";
            RIM_BACKGROUND[slot] = rim + ".Background";
            COOLDOWN_VISIBLE[slot] = cooldown + ".Visible";
            COOLDOWN_BAR[slot] = cooldown + ".Bar";
            COOLDOWN_VALUE[slot] = cooldown + ".Value";
            ERROR_VISIBLE[slot] = error + ".Visible";
            ERROR_BACKGROUND[slot] = error + ".Background";
        }
    }
}
