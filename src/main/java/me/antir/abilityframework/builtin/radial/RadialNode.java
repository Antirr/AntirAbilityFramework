package me.antir.abilityframework.builtin.radial;

import javax.annotation.Nonnull;

import java.util.List;

/**
 * One entry on a radial wheel — a slice, or a branch that fans further slices out of itself.
 *
 * <p>Five methods, of which a plain slice overrides two. That is the whole contract, and the
 * narrowness is the point: the wheel this replaces had sixteen, because every visual property was
 * its own question the renderer asked at the moment it happened to need the answer. Here a node
 * answers ONCE per frame, into a {@link RadialSlice.Builder}, and the renderer, the hub readout and
 * the frame diff all read the resulting value.
 *
 * <p>Only {@link #id()} and {@link #orderKey()} are fixed. They identify the node across rebuilds
 * (click routing) and across sessions (saved ordering), so they must not vary with state.
 *
 * <p>Implementations are usually built with {@link RadialNodes} rather than written out; the
 * interface is what a caller reaches for when a slice needs real logic behind it.
 *
 * @see RadialSlice for what a slice can express
 * @see RadialNodes for the builders
 */
public interface RadialNode
{
    /** Stable identity, routed back on click. Must not change with state. */
    @Nonnull
    String id();

    /**
     * Key this node is remembered by in a saved arrangement. Defaults to {@link #id()}; override
     * only when the id is not stable across sessions.
     */
    @Nonnull
    default String orderKey() {
        return id();
    }

    /**
     * Fills in everything the wheel will draw for this node this frame.
     *
     * <p>Called once per rebuild per node — including for nodes that turn out to be hidden, since
     * {@link RadialSlice#visible} is how a node says so. {@code out} arrives already
     * {@link RadialSlice.Builder#reset() reset}, and is reused across the whole frame, so an
     * implementation must not hold on to it.
     *
     * <p>Do not set {@code branch}: whether clicking expands is decided by the layout, from
     * whether {@link #children} actually produced anything visible.
     */
    void resolve(@Nonnull RadialContext ctx, @Nonnull RadialSlice.Builder out);

    /**
     * Sub-entries that fan out of this slice when it is clicked.
     *
     * <p>Resolved at most ONCE per wheel session and cached by the page, so an implementation that
     * has real work to do — walking an ability's states, querying a container — pays for it on the
     * first frame that needs it and never again. A node that returns a non-empty list becomes a
     * branch; one that returns nothing stays a leaf, whatever it intended.
     */
    @Nonnull
    default List<RadialNode> children(@Nonnull RadialContext ctx) {
        return List.of();
    }

    /**
     * A click landed on this slice.
     *
     * <p>One method for both buttons rather than two, because the pair almost always differ by a
     * flag rather than by a body — "arm this stance" versus "arm it AND cast it". A node that does
     * not care about the distinction ignores the parameter, which is also the safe default: the
     * wheel this replaces defaulted a right-click to the primary action, which meant right-clicking
     * a pure category dismissed the whole menu until every category was taught to opt out.
     *
     * <p>Never called for a branch on a left-click (that expands instead), nor for a slice that
     * resolved {@link RadialSlice#interactive} false.
     *
     * @param secondary true for a right-click
     */
    default void onSelect(@Nonnull RadialContext ctx, boolean secondary) {
    }

    /**
     * Whether picking this closes the wheel. False keeps it up for the next edit, which is what a
     * configurator wants — you retune a stance and the wheel is still there. A node that fires
     * something visible should close, because leaving a menu up over a cast that just went off
     * reads as a bug.
     *
     * <p>The two buttons routinely want opposite answers on the same slice, which is why the flag
     * is here too: left-clicking a stance arms it and the wheel stays up, while right-clicking arms
     * AND fires it.
     */
    default boolean closeOnSelect(@Nonnull RadialContext ctx, boolean secondary) {
        return true;
    }

    /**
     * The wheel was RELEASED onto this slice rather than clicked on it.
     *
     * <p>Defaults to {@link #onSelect}, so a node that does not care never notices the difference and
     * a held wheel behaves exactly like a clicked one. It exists because the two gestures sometimes
     * genuinely mean different things on the same slice: on a mode wheel a click on a sub-option
     * flips it, while letting go over that sub-option is the player choosing its PARENT — they
     * crossed into the fan to read it and released where their hand was, and toggling something on
     * the way out is not what they asked for.
     *
     * <p>Never called for a slice that resolved {@link RadialSlice#interactive} false, and never for
     * a release over nothing — a release into the gaps is how a held wheel is cancelled.
     */
    default void onCommit(@Nonnull RadialContext ctx) {
        onSelect(ctx, false);
    }

    /**
     * Whether a left click on this slice fans its children rather than running its action.
     *
     * <p>True is the ordinary reading of a branch and the right one for a folder: left to look
     * inside, right or double to take the thing itself.
     *
     * <p>False is for a node whose children are reached some OTHER way — a wheel with hover-expand
     * on, where the fan is already open by the time the cursor is on the parent. There the click is
     * unambiguously a choice, and swallowing it to expand something the player is already looking at
     * makes the parent feel unclickable: the first click appears to do nothing, because re-expanding
     * what is already expanded is a no-op.
     *
     * <p>Only ever consulted for a slice that HAS children. A leaf has nothing to expand into and
     * this says nothing about it.
     */
    default boolean expandsOnClick() {
        return true;
    }
}
