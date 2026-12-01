package me.antir.abilityframework.builtin.ability.data.cast;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.api.events.CastRequest;
import me.antir.abilityframework.builtin.ability.systems.AbilitySystems;

import java.util.List;

/**
 * A world-side thing that can raise a cast (a block, trigger volume, scheduled effect, command):
 * anything with no entity tick of its own. A source only builds and raises a {@link CastRequest};
 * loadout, level and learned checks happen in the request's dispatch. The pump visits sources once a
 * tick from a place holding a command buffer.
 *
 * <p>Code that already has a command buffer should call {@link AbilitySystems#activate} directly.
 */
public interface CastSource
{
    /** Debug name; also recorded on every request this source raises. */
    String name();

    /** Offers whatever this source raised since the last drain. Called once per tick. */
    void gather(GatherContext out);

    /**
     * Optimisation only: when every source answers no, an idle world skips the world-event bounce the
     * pump uses to get a command buffer. Default yes, since a source that cannot answer cheaply must
     * not be skipped.
     */
    default boolean hasPending(Store<EntityStore> store) {
        return true;
    }

    interface GatherContext
    {
        /** Passed per call because a source's queue is per-store while the source is global. */
        Store<EntityStore> store();

        /**
         * For a source that must change something before raising (e.g. a stance armed from a mode
         * wheel click, whose transitions must queue). Reads go through {@link #store()}.
         */
        CommandBuffer<EntityStore> commands();

        /** A request pre-stamped with this source's name. */
        CastRequest request(Ref<EntityStore> caster);

        void raise(CastRequest request);

        List<CastRequest> raised();
    }
}
