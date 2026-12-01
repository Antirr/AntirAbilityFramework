package me.antir.abilityframework.builtin.stance;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Where a stance parks its owner's ability bar, for a host that HAS ability bars.
 *
 * <p>This is the one thing a stance wants that a stance cannot know about. Everything else in this
 * module is a statement about engine input: which root a key runs, which item id the client derives
 * an idle from. A BAR is not — it belongs to whatever ability runtime the host installed, and
 * hardcoding one here is what used to make "put my keys somewhere else" drag a whole ability system
 * in behind it.
 *
 * <p>So the module holds a reference to this and nothing else, and the ability module fills it at
 * setup. With none installed, {@code Bar} and {@code Deselect} in a stance file are read, compiled
 * and then simply do not move anything, which is exactly what they should do on a server with no
 * bars to move.
 *
 * <p>Deliberately phrased in NAMES rather than in whatever a bar is. The stance holds the name of
 * the bar it displaced across a restart, so a name is what the seam has to speak in either
 * direction; handing back an object would mean this module either knew the type or erased it to
 * {@code Object}, and both are worse than a string that was already the persisted form.
 *
 * @see StanceModule#setFocus
 */
public interface StanceFocus
{
    /**
     * The focus nobody installed. Answers "this entity has no bars", which sends every caller down
     * the same path a stance that names no {@code Bar} already takes.
     */
    StanceFocus NONE = new StanceFocus()
    {
        @Nullable
        @Override
        public String activeBar(@Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull Ref<EntityStore> ref) {
            return null;
        }

        @Nullable
        @Override
        public String firstHeld(@Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull Ref<EntityStore> ref,
                                @Nonnull String[] candidates) {
            return null;
        }

        @Override
        public void focus(@Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull Ref<EntityStore> ref,
                          @Nonnull String bar, boolean deselect) {}
    };

    /** The bar this entity is focused on, or null when it has no layout at all. */
    @Nullable
    String activeBar(@Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull Ref<EntityStore> ref);

    /**
     * The first of {@code candidates} this entity actually HAS, or null while it has none of them.
     *
     * <p>One call rather than a "does it have this bar" the reconcile loops over, because the host
     * may have to bring a lazily built layout up to date before it can answer, and doing that once
     * per pass rather than once per candidate is the whole difference.
     *
     * <p>Null is a normal answer, not a failure: a stance can be entered before the content that
     * grants its bars has run, and the reconcile's heartbeat simply asks again.
     */
    @Nullable
    String firstHeld(@Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull Ref<EntityStore> ref,
                     @Nonnull String[] candidates);

    /**
     * Focuses {@code bar}, optionally clearing the selection on it.
     *
     * <p>Only ever called with a name {@link #firstHeld} just returned, so an implementation may
     * treat an unknown one as a no-op rather than as something to report.
     */
    void focus(@Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull Ref<EntityStore> ref,
               @Nonnull String bar, boolean deselect);
}
