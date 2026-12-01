package me.antir.abilityframework.builtin.radial.component;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.radial.RadialModule;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * A marker on somebody whose HOLD is being propped up for them, because a wheel has taken the mouse
 * away.
 *
 * <h2>Why a hold needs propping up at all</h2>
 * Opening a cursor page makes the client release the mouse so it can drive a pointer, and every live
 * interaction chain reports a release or a cancel on that tick. From the server's side that is
 * indistinguishable from the player letting go — so anything held open by a button dies the moment
 * its own menu appears, which is the one thing a menu must not do.
 *
 * <p>The wheel therefore asks {@link me.antir.abilityframework.builtin.radial.RadialHolds} to freeze
 * whatever the player was holding, and this component is what remembers to thaw it. The freeze is a
 * DEADLINE rather than a flag precisely so that losing this component — a disconnect, a world change
 * — costs a fraction of a second rather than a hold nobody can end.
 *
 * <h2>Letting go is a real answer, it just gets a moment</h2>
 * When the wheel closes the freeze is shortened to {@link #GRACE_TICKS} rather than dropped. A player
 * still holding the key has their own hold refresh within a tick or two and never notices; one who
 * has let go — the common case, since the menu took the mouse — gets half a second to put their
 * finger back before the hold ends on its own.
 *
 * <p>Nothing has to DETECT the re-press. The prop is simply removed, and whoever is really holding
 * the button wins: if that is the player, the ordinary hold keeps it alive; if it is nobody, the
 * runner's own sweep finishes it. That is why this never has to tell a resumed hold apart from an
 * abandoned one.
 *
 * <h2>The MENU id is stored, and it is what makes this generic</h2>
 * The grace starts when the player leaves the page that propped them up, not when they close any
 * page at all: somebody who dismissed the mode wheel and opened a different one has left the menu
 * that was holding their channel, whatever they went on to open. A version of this that asked "is
 * any radial up" would keep a channel frozen through an unrelated wheel.
 *
 * <p>Transient. It belongs to a page that is currently open, and a relog closes every page there is.
 */
public final class RadialHold implements Component<EntityStore>
{
    /**
     * How long somebody has to take their hold back once the wheel is gone.
     *
     * <p>Half a second, which is long enough to be a grace and short enough that a player who
     * genuinely walked away is not left holding. It is also comfortably longer than the ability
     * runner's own two-tick hold sweep, so the two never race: the freeze is still in force when the
     * client's first real hold arrives.
     */
    public static final int GRACE_TICKS = 10;

    /**
     * How far ahead the freeze is renewed while the wheel is open.
     *
     * <p>Short, and renewed by the sweep rather than set once and forgotten: a freeze is a promise to
     * hold somebody's input open, and a long one made by a page that then vanishes is a promise
     * nothing is left to keep. A second is far more than the sweep's own cadence needs and still
     * bounds the damage of every way this component can be lost.
     */
    public static final int RENEW_TICKS = 20;

    /** The page whose presence keeps the freeze alive. See the class note. */
    @Nonnull
    public String menuId = "";

    @Nullable
    public static ComponentType<EntityStore, RadialHold> getComponentType() {
        return RadialModule.holdType();
    }

    @Nullable
    public static RadialHold of(@Nonnull ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref)
    {
        if (ref == null || !ref.isValid()) return null;
        ComponentType<EntityStore, RadialHold> type = getComponentType();
        return type != null ? access.getComponent(ref, type) : null;
    }

    @Nonnull
    @Override
    public Component<EntityStore> clone()
    {
        RadialHold copy = new RadialHold();
        copy.menuId = this.menuId;
        return copy;
    }
}
