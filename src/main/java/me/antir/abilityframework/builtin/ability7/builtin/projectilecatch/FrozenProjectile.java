package me.antir.abilityframework.builtin.ability7.builtin.projectilecatch;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import javax.annotation.Nullable;

/**
 * On the frozen stand-in a caught projectile leaves behind: the snapshot it was built from, plus what
 * {@link CatchSystems.Hold} keeps moving while it hangs. Session-only, never saved.
 *
 * <p>{@link #facing} is the direction it will fly when released. It starts as the direction it was
 * travelling and turns with every push around the catcher, as does the model's yaw (kept at a fixed
 * offset from {@link #facing}'s heading, so a config's spawn rotation offset survives).
 */
public final class FrozenProjectile implements Component<EntityStore>
{
    @Nullable
    CaughtProjectile caught;
    /** Unit vector: where a release sends it. */
    final Vector3d facing = new Vector3d(0, 0, 1);
    /** Blocks per second a release gives back. */
    double speed;
    /** Body and head yaw minus {@link #facing}'s heading, both fixed at the catch. */
    float yawOffset, headYawOffset;
    /** Horizontal distance from the catcher's centre it is kept out at, so it never ends up inside them. */
    double keepOut;
    /** Distance from the catcher's centre it may drift to before it flies, on top of the field radius: a little past where it was caught. */
    double releaseAt;
    /** Which side it parts to when the catcher walks straight at it: +1 or -1, picked at the catch. */
    int side = 1;
    /** Where the catcher stood last tick, to tell walking into it from standing beside it. */
    final Vector3d lastCatcher = new Vector3d();
    boolean tracked;
    /** Absolute tick it is released on whatever happens; {@link Long#MAX_VALUE} = none. */
    long deadline = Long.MAX_VALUE;
    boolean released;

    public FrozenProjectile() {}

    public FrozenProjectile(CaughtProjectile caught)
    {
        this.caught = caught;
    }

    @Nullable
    public CaughtProjectile caught() {
        return caught;
    }

    /** The direction it will fly when released (live: it turns as it is pushed). */
    public Vector3d facing() {
        return facing;
    }

    public double speed() {
        return speed;
    }

    @Override
    public Component<EntityStore> clone()
    {
        FrozenProjectile f = new FrozenProjectile(caught);
        f.facing.set(facing);
        f.speed = speed;
        f.yawOffset = yawOffset;
        f.headYawOffset = headYawOffset;
        f.keepOut = keepOut;
        f.releaseAt = releaseAt;
        f.side = side;
        f.lastCatcher.set(lastCatcher);
        f.tracked = tracked;
        f.deadline = deadline;
        f.released = released;
        return f;
    }
}
