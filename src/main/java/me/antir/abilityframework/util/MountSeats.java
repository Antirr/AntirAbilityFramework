package me.antir.abilityframework.util;

import com.hypixel.hytale.builtin.mounts.MountedComponent;
import com.hypixel.hytale.component.Ref;
import org.joml.Vector3f;
import com.hypixel.hytale.protocol.MovementControllerType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Seats for passengers the framework attaches to an entity (nameplate holograms, readouts, carried
 * bodies). Vanilla drops a new passenger whose seat is already taken on the same carrier, so a
 * stack of holograms all on seat 0 would keep only the first one. Every framework mount gets its
 * own seat instead, numbered above anything a vanilla mount asset would use.
 */
public final class MountSeats
{
    /** Vanilla seats count up from 0 per mount asset; stay well clear of them. */
    private static final int FIRST_SEAT = 1 << 20;

    private static final AtomicInteger NEXT = new AtomicInteger(FIRST_SEAT);

    private MountSeats()
    {
    }

    /** A seat no other passenger holds. The index is server-only (never sent to the client). */
    public static int unique()
    {
        int seat = NEXT.getAndIncrement();
        if (seat < FIRST_SEAT)
        {
            // Wrapped after two billion mounts; restart the range.
            NEXT.set(FIRST_SEAT + 1);
            seat = FIRST_SEAT;
        }
        return seat;
    }

    /** A MountedComponent on its own seat, with no anchor node. */
    @Nonnull
    public static MountedComponent forEntity(@Nonnull Ref<EntityStore> carrier, @Nonnull Vector3f offset,
                                             @Nonnull MovementControllerType controller)
    {
        return MountedComponent.forEntity(carrier, unique(), null, offset, controller);
    }
}
