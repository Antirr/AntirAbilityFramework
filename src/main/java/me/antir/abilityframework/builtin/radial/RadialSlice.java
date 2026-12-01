package me.antir.abilityframework.builtin.radial;

import javax.annotation.Nonnull;

/**
 * One slice as it stands RIGHT NOW — the whole of what the wheel will draw for a node this frame,
 * resolved once and then never asked again.
 *
 * <p>This record is the change the rest of the package is built around. The wheel it replaces
 * asked each node fourteen separate questions per frame, several of them twice (the wedge and its
 * caption both wanted {@code active} and {@code interactive}, and {@code expandable} re-walked
 * {@code children}), and then asked a THIRD time when the cursor entered the slice — so a hovered
 * ability could report one affordability to its tile and another to the hub. Resolving into a value
 * type collapses that to one pass: the tile, the hub readout and the diff all read the same object,
 * so they cannot disagree.
 *
 * <h2>Value semantics are what make the diff cheap</h2>
 * A record gets {@code equals} for free, so "has this slice changed since the last frame?" is one
 * comparison rather than thirteen. That is what lets {@link ui.RadialPage} send commands only for
 * slots that actually moved — and, in turn, what makes a live cooldown tick affordable at all,
 * since a countdown frame ends up touching two commands on the two slices whose badge changed
 * instead of re-pushing all twenty-seven tiles.
 *
 * <h2>Cooldown is native</h2>
 * {@link #cooldown} and {@link #badge} sit here rather than in an ability-specific layer because
 * "this entry is recovering" is a thing any wheel wants to draw — a forge slot, a summon, a mount.
 * What is ability-specific is where the numbers come FROM, and that stays with whoever knows about
 * pools and charges; by the time a slice exists it is a fraction and a caption.
 *
 * <p>Every string is non-null; empty means "nothing to draw". Instances come from
 * {@link Builder}, which is reused across the slices of a frame so a rebuild allocates one record
 * per slice and nothing else.
 *
 * @param label       the caption drawn under the icon
 * @param icon        texture path from the custom-UI root, or empty
 * @param iconTint    {@code #rrggbbaa} multiplied over the icon, or empty for untinted
 * @param labelColor  {@code #rrggbbaa} override for the caption, or empty for the theme's default
 * @param description one-line explanation, shown in the hub while hovered
 * @param cost        the requirement line under the description — "40 CE", "2 charges"
 * @param badge       countdown caption on the tile ("2.4"), or empty
 * @param cooldown    how much recovery is still to run, 0 (ready) to 1 (just triggered)
 * @param visible     false omits the slice entirely — no ring position, no page slot
 * @param active      true marks this as the current selection (gold tile)
 * @param interactive false draws the slice but refuses its clicks, for read-only entries
 * @param affordable  false draws the blocked wash; still clickable, so the cast path can say why
 * @param branch      true when clicking expands rather than selects; set by the layout pass
 */
public record RadialSlice(
    @Nonnull String label,
    @Nonnull String icon,
    @Nonnull String iconTint,
    @Nonnull String labelColor,
    @Nonnull String description,
    @Nonnull String cost,
    @Nonnull String badge,
    float cooldown,
    boolean visible,
    boolean active,
    boolean interactive,
    boolean affordable,
    boolean branch)
{
    /** What an unresolved or hidden slot holds. Also the {@link Builder} reset state. */
    public static final RadialSlice HIDDEN =
        new RadialSlice("", "", "", "", "", "", "", 0.0f, false, false, true, true, false);

    // ======================== DIFF GROUPS ========================
    /**
     * Whether the icon/caption layer is unchanged. Split from the wedge because the two move on
     * completely different schedules: a caption is written once and then sits there for the life of
     * the wheel, while the wedge under it changes every time the selection or affordability does.
     *
     * <p>{@link #active} and {@link #interactive} are in here as well as in {@link #sameWedge}
     * because the caption's default colour is derived from them, so a selection moving has to
     * repaint the caption even though its text did not change.
     */
    public boolean sameContent(@Nonnull RadialSlice other)
    {
        return label.equals(other.label)
            && icon.equals(other.icon)
            && iconTint.equals(other.iconTint)
            && labelColor.equals(other.labelColor)
            && active == other.active
            && interactive == other.interactive;
    }

    /** Whether the wedge's four button tints, its rim and its blocked wash are unchanged. */
    public boolean sameWedge(@Nonnull RadialSlice other)
    {
        return active == other.active
            && interactive == other.interactive
            && affordable == other.affordable;
    }

    /**
     * Whether the recovery layer is unchanged — the one group a live wheel expects to move on its
     * own, and the reason the diff is grouped at all rather than being a flat "resend the slot".
     */
    public boolean sameCooldown(@Nonnull RadialSlice other) {
        return cooldown == other.cooldown && badge.equals(other.badge);
    }

    /** Whether the hub would read the same for this slice — what a hover update compares. */
    public boolean sameReadout(@Nonnull RadialSlice other)
    {
        return label.equals(other.label)
            && description.equals(other.description)
            && cost.equals(other.cost)
            && badge.equals(other.badge)
            && affordable == other.affordable;
    }

    /** A copy with {@link #branch} forced — the layout's one write, once it knows about children. */
    @Nonnull
    public RadialSlice asBranch(boolean value)
    {
        if (branch == value) return this;
        return new RadialSlice(label, icon, iconTint, labelColor, description, cost, badge,
            cooldown, visible, active, interactive, affordable, value);
    }

    /** A copy with {@link #visible} forced — used to auto-hide a branch whose children all vanished. */
    @Nonnull
    public RadialSlice asVisible(boolean value)
    {
        if (visible == value) return this;
        return new RadialSlice(label, icon, iconTint, labelColor, description, cost, badge,
            cooldown, value, active, interactive, affordable, branch);
    }

    // ======================== BUILDER ========================
    @Nonnull
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Fills a slice a property at a time. One instance is reused for every slice of a frame — a
     * node resolves into it, the frame takes the record, {@link #reset} wipes it for the next node
     * — so a full rebuild allocates the records and nothing more.
     *
     * <p>Setters take plain values rather than lambdas. That is the other half of resolving once:
     * the old builder needed a {@code Function<RadialContext, ?>} per property because it was
     * storing a QUESTION to be asked later, and eighteen of those cost three hundred lines of
     * paired overloads. A resolve is handed the context, so it can just answer.
     */
    public static final class Builder
    {
        private String label = "";
        private String icon = "";
        private String iconTint = "";
        private String labelColor = "";
        private String description = "";
        private String cost = "";
        private String badge = "";
        private float cooldown;
        private boolean visible = true;
        private boolean active;
        private boolean interactive = true;
        private boolean affordable = true;

        private Builder() {}

        public Builder label(String value)
        {
            this.label = value != null ? value : "";
            return this;
        }

        public Builder icon(String value)
        {
            this.icon = value != null ? value : "";
            return this;
        }

        public Builder iconTint(String value)
        {
            this.iconTint = value != null ? value : "";
            return this;
        }

        public Builder labelColor(String value)
        {
            this.labelColor = value != null ? value : "";
            return this;
        }

        public Builder description(String value)
        {
            this.description = value != null ? value : "";
            return this;
        }

        public Builder cost(String value)
        {
            this.cost = value != null ? value : "";
            return this;
        }

        /** The recovery sweep and its countdown caption, which always move together. */
        public Builder cooldown(float fraction, String badgeText)
        {
            this.cooldown = fraction > 0.0f ? Math.min(1.0f, fraction) : 0.0f;
            this.badge = badgeText != null ? badgeText : "";
            return this;
        }

        public Builder visible(boolean value)
        {
            this.visible = value;
            return this;
        }

        public Builder active(boolean value)
        {
            this.active = value;
            return this;
        }

        public Builder interactive(boolean value)
        {
            this.interactive = value;
            return this;
        }

        public Builder affordable(boolean value)
        {
            this.affordable = value;
            return this;
        }

        /** Copies another slice's properties in — how a static prototype seeds a live resolve. */
        @Nonnull
        public Builder from(@Nonnull RadialSlice slice)
        {
            label = slice.label;
            icon = slice.icon;
            iconTint = slice.iconTint;
            labelColor = slice.labelColor;
            description = slice.description;
            cost = slice.cost;
            badge = slice.badge;
            cooldown = slice.cooldown;
            visible = slice.visible;
            active = slice.active;
            interactive = slice.interactive;
            affordable = slice.affordable;
            return this;
        }

        @Nonnull
        public Builder reset() {
            return from(HIDDEN).visible(true);
        }

        /** {@code branch} is left false here — only the layout knows whether children survived. */
        @Nonnull
        public RadialSlice build()
        {
            return new RadialSlice(label, icon, iconTint, labelColor, description, cost, badge,
                cooldown, visible, active, interactive, affordable, false);
        }
    }
}
