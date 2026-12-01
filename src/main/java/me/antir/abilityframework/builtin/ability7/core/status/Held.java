package me.antir.abilityframework.builtin.ability7.core.status;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.component.CastState;

import javax.annotation.Nonnull;

/**
 * A status with the two ways out a cast needs: a deadline, and the cast that raised it. Either, both or
 * neither. A held status lapses when its deadline passes or when that cast stops running, so a guard
 * raised by a move comes down with the move however it ends, with no {@code EndGuard} to forget.
 *
 * <p>Deadlines are absolute ticks: session-only, which is why a {@code Lapsing} status cannot be
 * registered as persisted.
 */
public abstract class Held implements Status.Lapsing
{
    /** Absolute tick it lapses on; {@link Long#MAX_VALUE} = no deadline. */
    protected long until = Long.MAX_VALUE;
    /** The lane of the cast it lasts for, or -1 when it is not bound to a cast. */
    protected int lane = -1;
    protected int castId;

    public long until() {
        return until;
    }

    public void until(long tick) {
        this.until = tick;
    }

    /** Lasts while the carrier's cast {@code castId} keeps running on {@code lane}. */
    public void bind(int lane, int castId)
    {
        this.lane = lane;
        this.castId = castId;
    }

    public boolean bound() {
        return lane >= 0;
    }

    @Override
    public boolean lapsed(@Nonnull ComponentAccessor<EntityStore> access, @Nonnull Ref<EntityStore> carrier, long now)
    {
        if (now >= until) return true;
        if (lane < 0) return false;
        CastState cast = access.getComponent(carrier, Ability7.castStateType());
        if (cast == null || lane >= CastState.LANES) return true;
        CastState.Lane l = cast.lane(lane);
        return l.idle() || l.castId != castId;
    }

    // Re-abstracted: otherwise Object's protected clone() is taken as the implementation and javac refuses it.
    @Override
    public abstract Component<EntityStore> clone();

    /** Copies the lifetime fields into a clone. */
    protected <H extends Held> H copyHeld(H into)
    {
        into.until = until;
        into.lane = lane;
        into.castId = castId;
        return into;
    }
}
