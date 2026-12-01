package me.antir.abilityframework.builtin.radial;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Builders for {@link RadialNode}. A wheel is a list of declarations rather than a class per slice.
 *
 * <pre>{@code
 * RadialNodes.leaf("dash")
 *     .label("Dash").icon("Icons/Abilities/Dash.png")
 *     .onSelect((ctx, secondary) -> cast(ctx, "Combat_Dash"))
 *     .build()
 * }</pre>
 *
 * <h2>Static properties are values, live ones are one hook</h2>
 * A caption that never changes is written straight into a prototype slice at declaration time and
 * copied on every resolve. Only what actually varies goes through {@link Builder#live}, which runs
 * after the prototype is copied in and can overwrite any of it:
 *
 * <pre>{@code
 * RadialNodes.leaf("shrine")
 *     .label("Blade Shrine").icon("Icons/Shrine.png")
 *     .live((ctx, out) -> out.cooldown(fraction(ctx), badge(ctx)).affordable(energy(ctx) >= 400))
 *     .onSelect((ctx, secondary) -> open(ctx))
 *     .build()
 * }</pre>
 *
 * <p>The split is what makes this file a tenth of the size of the builder it replaces. That one
 * stored a {@code Function<RadialContext, ?>} for each of eighteen properties — because the node
 * was keeping a QUESTION to be asked later — and so needed a constant overload and a lambda
 * overload for every one of them, plus a hundred-and-twenty-line class to delegate them all back.
 * A resolve is handed the context, so a live property can just answer, and a static one never has
 * to become a lambda at all.
 */
public final class RadialNodes
{
    private RadialNodes() {}

    // ======================== LABELS ========================
    /**
     * Splits a camelCase identifier into words — the fallback caption for anything with no authored
     * display name, so an unlabelled {@code AllOutOffence} reads as "All Out Offence" instead of
     * shouting its identifier.
     *
     * <p>Here rather than with any one wheel because every source needs it and they must agree: two
     * wheels showing the same thing should caption it the same way, without forcing every existing
     * asset to be relabelled at once.
     */
    @Nonnull
    public static String prettify(@Nonnull String name)
    {
        StringBuilder out = new StringBuilder(name.length() + 4);
        for (int i = 0; i < name.length(); i++)
        {
            char c = name.charAt(i);
            if (i > 0 && Character.isUpperCase(c) && !Character.isUpperCase(name.charAt(i - 1))) out.append(' ');
            out.append(c);
        }
        return out.toString();
    }

    // ======================== BUILDERS ========================
    /** A slice that acts when picked. */
    @Nonnull
    public static Builder leaf(@Nonnull String id) {
        return new Builder(id);
    }

    /**
     * A slice whose children fan out of it when clicked.
     *
     * <p>It hides itself when nothing underneath it is visible, so an empty category never occupies
     * a ring position — the rule that keeps a wheel of categories honest as the player's unlocks
     * change. That test costs nothing extra: the layout has already resolved the children to decide
     * whether this is a branch at all.
     *
     * <p>A branch has no action by default, so a right-click on one is inert rather than closing
     * the wheel. Give it an {@link Builder#onSelect} to make right-click (and double-left-click)
     * mean "just do the default thing" — an ability that fans into its modes and is also castable
     * as it stands.
     */
    @Nonnull
    public static Builder branch(@Nonnull String id, @Nonnull Function<RadialContext, List<RadialNode>> children)
    {
        return new Builder(id).children(children).closeOnSelect(false);
    }

    /** As above for a child list that is already in hand. */
    @Nonnull
    public static Builder branch(@Nonnull String id, @Nonnull List<RadialNode> children) {
        return branch(id, ctx -> children);
    }

    /**
     * A node assembled from a static prototype plus optional live refinement.
     *
     * <p>Every visual setter here writes the prototype. Anything that has to be re-read per frame
     * goes in {@link #live}.
     */
    public static final class Builder
    {
        private final String id;
        private String orderKey;
        private final RadialSlice.Builder prototype = RadialSlice.builder();

        @Nullable
        private BiConsumer<RadialContext, RadialSlice.Builder> live;
        @Nullable
        private Function<RadialContext, List<RadialNode>> children;
        @Nullable
        private BiConsumer<RadialContext, Boolean> onSelect;
        /** What a RELEASE onto this slice means, when that differs from a click. */
        @Nullable
        private Consumer<RadialContext> onCommit;
        @Nullable
        private CloseRule closeRule;
        /** Whether a left click fans this node's children instead of running its action. */
        private boolean expandOnClick = true;

        private Builder(String id)
        {
            this.id = id;
            this.orderKey = id;
        }

        public Builder label(String value)
        {
            prototype.label(value);
            return this;
        }

        public Builder icon(String value)
        {
            prototype.icon(value);
            return this;
        }

        public Builder iconTint(String value)
        {
            prototype.iconTint(value);
            return this;
        }

        public Builder labelColor(String value)
        {
            prototype.labelColor(value);
            return this;
        }

        public Builder description(String value)
        {
            prototype.description(value);
            return this;
        }

        public Builder cost(String value)
        {
            prototype.cost(value);
            return this;
        }

        public Builder active(boolean value)
        {
            prototype.active(value);
            return this;
        }

        public Builder visible(boolean value)
        {
            prototype.visible(value);
            return this;
        }

        /**
         * False draws the slice but refuses its clicks — for a read-only entry that exists to say
         * WHICH KEY runs what. The wheel recesses these and kills their hover highlight so they do
         * not promise an action they cannot deliver.
         */
        public Builder interactive(boolean value)
        {
            prototype.interactive(value);
            return this;
        }

        public Builder affordable(boolean value)
        {
            prototype.affordable(value);
            return this;
        }

        public Builder cooldown(float fraction, String badge)
        {
            prototype.cooldown(fraction, badge);
            return this;
        }

        /**
         * Everything that has to be re-read per frame. Runs on each resolve with the prototype
         * already copied in, so it can leave most properties alone and overwrite the few that move.
         */
        public Builder live(BiConsumer<RadialContext, RadialSlice.Builder> value)
        {
            this.live = value;
            return this;
        }

        /** Sub-entries; resolved at most once per wheel session and cached by the page. */
        public Builder children(Function<RadialContext, List<RadialNode>> value)
        {
            this.children = value;
            return this;
        }

        public Builder children(List<RadialNode> value)
        {
            this.children = ctx -> value;
            return this;
        }

        /** @param value receives {@code true} for a right-click */
        public Builder onSelect(BiConsumer<RadialContext, Boolean> value)
        {
            this.onSelect = value;
            return this;
        }

        /** As above for a node that treats both buttons alike, which is the common case. */
        public Builder onSelect(Consumer<RadialContext> value)
        {
            this.onSelect = (ctx, secondary) -> value.accept(ctx);
            return this;
        }

        /**
         * What letting go of a HELD wheel over this slice does, when that is not what a click does.
         *
         * <p>Unset, a release runs {@link #onSelect} and the two gestures are the same thing — which
         * is right for almost every slice. Set, it is because the slice sits inside something the
         * cursor has to cross to read: releasing there is the player choosing what they crossed INTO
         * rather than flipping what they landed on.
         */
        public Builder onCommit(Consumer<RadialContext> value)
        {
            this.onCommit = value;
            return this;
        }

        /**
         * Whether a left click on this slice OPENS it rather than taking it.
         *
         * <p>Leave it true for a folder. Turn it off on a wheel whose children are reached by hover:
         * there the fan is already open when the cursor arrives, so a click that expanded instead of
         * choosing would read as the slice not responding.
         */
        public Builder expandOnClick(boolean value)
        {
            this.expandOnClick = value;
            return this;
        }

        public Builder closeOnSelect(boolean value)
        {
            this.closeRule = (ctx, secondary) -> value;
            return this;
        }

        /** Separate answers per button — arm on left and keep the wheel, arm-and-fire on right. */
        public Builder closeOnSelect(boolean primary, boolean secondary)
        {
            this.closeRule = (ctx, isSecondary) -> isSecondary ? secondary : primary;
            return this;
        }

        public Builder closeOnSelect(CloseRule value)
        {
            this.closeRule = value;
            return this;
        }

        public Builder orderKey(String value)
        {
            this.orderKey = value;
            return this;
        }

        @Nonnull
        public RadialNode build() {
            return new Declared(this);
        }
    }

    /** Whether a pick closes the wheel; {@code secondary} is true for a right-click. */
    @FunctionalInterface
    public interface CloseRule
    {
        boolean closes(@Nonnull RadialContext ctx, boolean secondary);
    }

    // ======================== ONE-OFF RESOLUTION ========================
    /**
     * Resolves a node outside a frame, for a caller that wants to ask a node about itself.
     *
     * <p>The usual reason is a branch deciding whether it is worth showing at all: "does expanding
     * this reveal anything the caster can reach". The wheel does that test itself for a node's
     * direct children, but a caller building a two-level tree by hand may need to ask a level
     * deeper.
     *
     * <p>Allocates a builder per call, unlike the frame — which reuses one across all
     * {@value me.antir.abilityframework.builtin.radial.ui.RadialFrame#TOTAL_SLOTS} slices — so this
     * is for the occasional question, not for rendering.
     */
    @Nonnull
    public static RadialSlice resolve(@Nonnull RadialNode node, @Nonnull RadialContext ctx)
    {
        RadialSlice.Builder out = RadialSlice.builder();
        node.resolve(ctx, out);
        return out.build();
    }

    /** Shorthand for {@code resolve(node, ctx).visible()}. */
    public static boolean isVisible(@Nonnull RadialNode node, @Nonnull RadialContext ctx) {
        return resolve(node, ctx).visible();
    }

    // ======================== THE DECLARED NODE ========================
    /**
     * The concrete node. Holds the prototype as a finished {@link RadialSlice} rather than as a
     * live builder, so it is immutable and safe to share between two players' wheels — the frame's
     * builder is what gets written, and the prototype is only ever copied out of.
     */
    private static final class Declared implements RadialNode
    {
        private final String id;
        private final String orderKey;
        private final RadialSlice prototype;
        @Nullable
        private final BiConsumer<RadialContext, RadialSlice.Builder> live;
        @Nullable
        private final Function<RadialContext, List<RadialNode>> children;
        @Nullable
        private final BiConsumer<RadialContext, Boolean> onSelect;
        @Nullable
        private final Consumer<RadialContext> onCommit;
        @Nullable
        private final CloseRule closeRule;
        private final boolean expandOnClick;

        private Declared(Builder b)
        {
            this.id = b.id;
            this.orderKey = b.orderKey;
            this.prototype = b.prototype.build();
            this.live = b.live;
            this.children = b.children;
            this.onSelect = b.onSelect;
            this.onCommit = b.onCommit;
            this.closeRule = b.closeRule;
            this.expandOnClick = b.expandOnClick;
        }

        @Override
        @Nonnull
        public String id() {
            return id;
        }

        @Override
        @Nonnull
        public String orderKey() {
            return orderKey;
        }

        @Override
        public void resolve(@Nonnull RadialContext ctx, @Nonnull RadialSlice.Builder out)
        {
            out.from(prototype);
            if (live != null) live.accept(ctx, out);
        }

        @Override
        @Nonnull
        public List<RadialNode> children(@Nonnull RadialContext ctx)
        {
            if (children == null) return List.of();
            List<RadialNode> resolved = children.apply(ctx);
            return resolved != null ? resolved : List.of();
        }

        @Override
        public void onSelect(@Nonnull RadialContext ctx, boolean secondary)
        {
            if (onSelect != null) onSelect.accept(ctx, secondary);
        }

        @Override
        public boolean expandsOnClick() {
            return expandOnClick;
        }

        @Override
        public void onCommit(@Nonnull RadialContext ctx)
        {
            if (onCommit != null) onCommit.accept(ctx);
            else RadialNode.super.onCommit(ctx);
        }

        @Override
        public boolean closeOnSelect(@Nonnull RadialContext ctx, boolean secondary)
        {
            // A node with no action at all must not dismiss the wheel: a right-click reaches here
            // on a pure branch, and closing would make the one gesture that means "nothing to do"
            // the most destructive thing on the menu.
            if (closeRule != null) return closeRule.closes(ctx, secondary);
            return onSelect != null;
        }
    }
}
