package me.antir.abilityframework.builtin.radial;

import me.antir.abilityframework.builtin.radial.ui.RadialPage;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The registry of NAMED wheels, so a radial can be opened from data without an action class of its
 * own: a consumer registers where a wheel's slices come from, and anything holding a name can open
 * it.
 *
 * <pre>
 * // once, at module bootstrap
 * RadialRegistry.register("BarrierVows", (ctx, arg) -&gt; nodesFor(ctx, arg));
 *
 * // thereafter, from any ability
 * { "Type": "OpenRadial", "Radial": "BarrierVows" }
 * </pre>
 *
 * <p>This is the seam the built-in wheels grew up without. State, ability and summon wheels each
 * arrived as a bespoke action or interaction, so every new one cost a class, a codec and a
 * registration — and none of them could be reached from data that did not already know about it. A
 * radial registered here costs a lambda, and the author picks it by name.
 *
 * <p>Sources answer against a {@link RadialContext} — an entity and a store — rather than against
 * anything ability-shaped. A wheel that needs to know which ability opened it takes that through
 * {@code arg}, which keeps this registry usable by a mod with no ability system at all.
 */
public final class RadialRegistry
{
    /**
     * Where one named wheel's slices come from. Returning an empty list means "nothing to show",
     * and the open is abandoned rather than putting an empty wheel on screen.
     */
    @FunctionalInterface
    public interface RadialSource
    {
        /**
         * @param arg the opener's one parameter, verbatim — for a wheel that serves more than one
         *            subject (which barrier, which category). Empty when the caller named none, and
         *            the source is then expected to derive it from {@code ctx} or to have only one
         *            subject to serve.
         */
        @Nonnull
        List<RadialNode> nodes(@Nonnull RadialContext ctx, @Nonnull String arg);

        /**
         * The same, told which BUTTON the opener was on — for a wheel whose pick is a press rather
         * than a cast.
         *
         * <p>A wheel is not a button, and almost every source is right not to care. The exception is
         * a picker whose slice re-points a loadout slot and then presses it: "press it as what" has
         * exactly one honest answer, which is the key the player was already holding when the wheel
         * came up. Guessing {@code Primary} would be a framework opinion about a project's buttons,
         * and pressing with no button at all runs the ability's unbound move — which for anything
         * built out of {@code Moves} is nothing, silently. See {@code AbilityNodes.tap}.
         *
         * <p>Defaults to {@link #nodes(RadialContext, String)}, so a source that does not press
         * anything never has to mention it.
         *
         * @param input the opener's button SPELLING, or empty when it named none
         */
        @Nonnull
        default List<RadialNode> nodes(@Nonnull RadialContext ctx, @Nonnull String arg, @Nonnull String input) {
            return nodes(ctx, arg);
        }

        /** Title when the caller names none; empty falls back to the radial id. */
        @Nonnull
        default String title(@Nonnull RadialContext ctx, @Nonnull String arg) {
            return "";
        }

        /**
         * What the player is told when {@link #nodes} came back empty. Empty says nothing at all.
         *
         * <p>Here rather than on the opener because only the source knows WHY it is empty — "nothing
         * slotted in this bar" and "you know no summons" are the same failure to an interaction and
         * completely different sentences to a player. It is also the last thing that made a
         * per-wheel interaction class worth writing: with this, one generic opener serves every
         * registered radial.
         */
        @Nonnull
        default String emptyMessage() {
            return "";
        }

        /**
         * Which saved arrangement this open should use, when the radial is really more than one
         * wheel behind one name. Empty — the usual answer — takes {@link #layoutId(String)}.
         *
         * <p>One registered name can serve genuinely different sets of slices: a wheel built from
         * whichever loadout bar is in hand shows a combat bar's abilities in one breath and a
         * utility bar's toggles plus its standing choices in the next. A saved arrangement is a list
         * of slice ids, so filing both under one id interleaves two orders that were never meant to
         * meet — dragging a vow into place in one wheel moves nothing in the other and leaves a hole
         * where it used to be.
         *
         * <p>On the SOURCE rather than as a parameter to {@link #open} because only the source knows
         * that it has more than one wheel in it, and because the ordering command has to be able to
         * reach the same answer without re-deriving the split.
         */
        @Nonnull
        default String layoutId(@Nonnull RadialContext ctx, @Nonnull String arg) {
            return "";
        }

        /**
         * Whether crossing a branch on this wheel fans it open.
         *
         * <p>A property of the WHEEL rather than of the server — a mode wheel held open under a
         * finger is explored by moving the cursor and has nowhere else to put its sub-options, while
         * a cast wheel of twenty-seven abilities wants the cursor to be able to travel across it
         * without opening things. Defaults to the server's own setting, which is what every wheel got
         * before a source could say.
         */
        default boolean expandsOnHover() {
            return RadialPage.hoverExpands;
        }

        /**
         * Steps whatever this wheel is a picker FOR, one entry forward or back, WITHOUT opening it.
         *
         * <p>The other half of a hold-to-open wheel, and the reason it belongs on the source rather
         * than on the opener: one key is two gestures — a tap steps to the next thing, a hold shows
         * you all of them — and the opener has no idea what "the next thing" is. A source that knows
         * how to build a wheel of modes already knows how to walk that list; this is the same roster
         * read one entry at a time.
         *
         * <p>Walk the AVAILABLE entries, not the full roster, so a locked one is never a dead press
         * the player has to tap past. Returning null means "nothing to step to", and the opener says
         * nothing rather than announcing a move that did not happen.
         *
         * <p>WRITE through {@link RadialContext#writer()}. This is reached from an interaction's
         * tick, which is inside the store's own processing, so a {@code Store.ensureAndGetComponent}
         * here throws "Store is currently processing!" and takes the whole chain down.
         *
         * @param step {@code +1} forward, {@code -1} back; wrapping is the source's own
         * @return what it landed on, for the opener to announce, or null when it did not move
         */
        @Nullable
        default Cycled cycle(@Nonnull RadialContext ctx, @Nonnull String arg, int step) {
            return null;
        }
    }

    /**
     * What a {@link RadialSource#cycle} landed on, said out loud.
     *
     * <p>A tap SHOWS nothing — the wheel is not up, the pose has not changed, and the only evidence
     * anything moved is what starts happening a moment later. So the source hands back a caption and
     * the opener puts it on screen; the alternative is every source reaching for a packet handler to
     * say the one sentence it was always going to say.
     */
    public record Cycled(@Nonnull String label, @Nonnull String description)
    {
        public Cycled(@Nonnull String label) {
            this(label, "");
        }
    }

    private static final Map<String, RadialSource> REGISTRY = new LinkedHashMap<>();

    private RadialRegistry() {}

    /**
     * Registers a radial under a name. Re-registering replaces, so a consumer can override a
     * built-in radial with its own.
     */
    public static void register(@Nonnull String id, @Nonnull RadialSource source) {
        REGISTRY.put(id, source);
    }

    @Nullable
    public static RadialSource get(@Nullable String id) {
        return id == null || id.isEmpty() ? null : REGISTRY.get(id);
    }

    public static boolean exists(@Nullable String id) {
        return get(id) != null;
    }

    /** Registered radial names — what a bad {@code "Radial"} value gets told it could have said. */
    @Nonnull
    public static Set<String> ids() {
        return REGISTRY.keySet();
    }

    /**
     * The id a registered radial's saved arrangement is filed under.
     *
     * <p>Namespaced so a registered wheel called {@code Summons} cannot collide with a directly
     * opened one that chose the same string for itself. One method rather than a prefix spelled out
     * at each call site, because the opener and the ordering command have to agree on it exactly or
     * a player's arrangement silently stops applying.
     */
    @Nonnull
    public static String layoutId(@Nonnull String radial) {
        return "radial:" + radial;
    }

    /**
     * Opens a registered radial. The one call an opener needs, so an action, an interaction and a
     * command do not each re-derive the id prefix and the title fallback three slightly different
     * ways.
     *
     * @param title empty to take the source's own, then the radial id
     * @return false when nothing is registered under that name, or the wheel had nothing to show
     */
    public static boolean open(@Nonnull RadialContext ctx, @Nonnull String radial,
                               @Nonnull String arg, @Nonnull String title) {
        return open(ctx, radial, arg, title, "");
    }

    /**
     * The same, naming the BUTTON the opener was on — see
     * {@link RadialSource#nodes(RadialContext, String, String)}. Empty for an opener that has none.
     */
    public static boolean open(@Nonnull RadialContext ctx, @Nonnull String radial,
                               @Nonnull String arg, @Nonnull String title, @Nonnull String input)
    {
        RadialSource source = get(radial);
        if (source == null) return false;
        // A press while the wheel is up must not restack it — repeated taps on the key that opened
        // it are then harmless instead of leaving a stack of pages to dismiss one at a time.
        if (RadialPage.isOpenFor(ctx.store(), ctx.ref())) return true;

        List<RadialNode> nodes = source.nodes(ctx, arg, input);
        if (nodes.isEmpty()) return false;

        String heading = !title.isEmpty() ? title : source.title(ctx, arg);
        String layout = source.layoutId(ctx, arg);
        return RadialPage.open(ctx.store(), ctx.ref(), !layout.isEmpty() ? layout : layoutId(radial),
            !heading.isEmpty() ? heading : radial, nodes, null, source.expandsOnHover());
    }

    /**
     * Steps a registered radial one entry without opening it — see {@link RadialSource#cycle}.
     *
     * @return what it landed on, or null when nothing is registered under that name or it did not move
     */
    @Nullable
    public static Cycled cycle(@Nonnull RadialContext ctx, @Nonnull String radial, @Nonnull String arg, int step)
    {
        RadialSource source = get(radial);
        return source != null ? source.cycle(ctx, arg, step) : null;
    }
}
