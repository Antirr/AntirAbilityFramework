package me.antir.abilityframework.builtin.radial;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.radial.component.RadialHold;
import me.antir.abilityframework.builtin.radial.ui.RadialPage;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Holding somebody's input open while a wheel has the mouse — the seam, and the two calls either end
 * of it use.
 *
 * <h2>Why this is a seam and not just a call to the ability runtime</h2>
 * The problem is the radial module's: opening a cursor page makes the client let go of the mouse, so
 * anything the player was holding reports a release on the tick the wheel appears. The FIX is not the
 * radial module's, because only whoever owns the hold knows how to suspend one — for this framework
 * that is a cast's {@code frozenUntil}, and for a mod with no ability system it may be nothing at all.
 *
 * <p>This package imports nothing ability-shaped on purpose (see {@link RadialModule}), so the wheel
 * asks through a {@link Keeper} that somebody else installs. {@code AbilityRadialModule} installs the
 * cast freeze; a build without it leaves the default, which answers "nothing to hold" and makes
 * {@code HoldCast} a no-op rather than a crash. That degradation is the right one — a wheel that
 * cannot prop a channel up still works as a wheel.
 *
 * @see RadialHold for the marker and the two deadlines
 */
public final class RadialHolds
{
    /**
     * How a hold is suspended and handed back, for whoever owns holds in this build.
     *
     * <p>One method, because extending and SHORTENING are the same instruction: handing back a
     * smaller deadline is how the thing that froze something says "I am done, give them this long to
     * take it back", and a tick already past thaws it outright.
     */
    @FunctionalInterface
    public interface Keeper
    {
        /**
         * @return whether anything was actually found to hold — false means this player had no live
         *         hold, which is not an error and simply means there was nothing to protect
         */
        boolean freeze(@Nonnull ComponentAccessor<EntityStore> access, @Nonnull Ref<EntityStore> ref, long untilTick);
    }

    /** Answers "nothing to hold" until somebody installs better. See the class note. */
    private static volatile Keeper keeper = (access, ref, untilTick) -> false;

    private RadialHolds() {}

    /**
     * Installs the keeper. Called once at module bootstrap by whoever owns holds; re-installing
     * replaces, so a consumer can override the framework's own.
     */
    public static void install(@Nonnull Keeper newKeeper) {
        keeper = newKeeper;
    }

    /** Suspends this player's hold until {@code untilTick}, through whatever keeper is installed. */
    public static boolean freeze(@Nonnull ComponentAccessor<EntityStore> access, @Nonnull Ref<EntityStore> ref,
                                 long untilTick) {
        return keeper.freeze(access, ref, untilTick);
    }

    /**
     * Props up whatever this player is holding and marks them for the sweep to keep propping.
     *
     * <p>Called as the wheel goes up rather than left to the sweep, so the very first tick after the
     * page opens is already covered: the ability runner's hold grace is two ticks, and a sweep that
     * had to notice the page first would be racing it.
     *
     * <p>The WRITER is the caller's and has to be. This runs from inside an interaction's tick, which
     * is inside the store's own processing, so attaching a component through the store there throws
     * "Store is currently processing!" and takes the whole chain down. Reads still go to the store.
     *
     * @param menuId the page whose presence keeps the freeze alive; empty reads the open page's own
     */
    public static void begin(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                             @Nonnull ComponentAccessor<EntityStore> writer, @Nonnull String menuId)
    {
        ComponentType<EntityStore, RadialHold> type = RadialHold.getComponentType();
        if (type == null) return;

        long tick = store.getExternalData().getWorld().getTick();
        freeze(writer, ref, tick + RadialHold.RENEW_TICKS);

        // READ, then PUT — never ensureAndGetComponent. A CommandBuffer's ensure reads only the
        // committed store and queues an addComponent, so two writers reaching this in one tick both
        // see null, both queue an add, and the second flush throws "Entity already contains component
        // type" and takes the world thread with it. putComponent is add-or-replace and cannot: a
        // second opener in the same tick clobbers the first, which for a marker whose whole payload
        // is a menu id is the right answer anyway — the newer page is the one that has the mouse.
        RadialHold hold = writer.getComponent(ref, type);
        if (hold == null) hold = new RadialHold();

        hold.menuId = !menuId.isEmpty() ? menuId : menuIdOf(store, ref);
        writer.putComponent(ref, type, hold);
    }

    /** The id of the wheel this player currently has open, or empty for none. */
    @Nonnull
    public static String menuIdOf(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref)
    {
        RadialPage page = RadialPage.openFor(store, ref);
        String menuId = page != null ? page.menuId() : null;
        return menuId != null ? menuId : "";
    }

    /**
     * Whether the page this hold was begun for is still the one open.
     *
     * <p>Asked by MENU ID rather than "is any radial up", because a player who closed the wheel that
     * froze them and opened some other wheel has left the menu that was holding their input — and
     * leaving it is what starts the grace, whatever they went on to open.
     */
    public static boolean stillOpen(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                                    @Nullable RadialHold hold)
    {
        if (hold == null) return false;
        // An empty id means the wheel was gone before the id could be read. Treating that as "still
        // open" would strand the freeze on a page that never existed, so it reads as closed and the
        // grace starts immediately — which is exactly what happened.
        if (hold.menuId.isEmpty()) return false;

        RadialPage page = RadialPage.openFor(store, ref);
        return page != null && hold.menuId.equals(page.menuId());
    }
}
