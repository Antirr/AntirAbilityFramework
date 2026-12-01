package me.antir.abilityframework.builtin.ability3.component.Marker;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The one place suppressor components push their key into (and lift it from) a suppressible mark.
 * A suppressor may fire before its target mark exists (raise immunity, then walk into the domain),
 * so {@link #suppress} creates a bare carrier when the mark is absent — harmless, since a mark with
 * no owner is never itself a wave target.
 *
 * <p>Called from suppressor {@link com.hypixel.hytale.component.system.RefChangeSystem} add/remove
 * callbacks, which run while the store is <em>processing</em> (a marker add can itself be a deferred
 * buffer op being consumed). Reads and existing-object mutation are fine there, but the structural
 * add/remove of the carrier component MUST be deferred through the callback's {@link CommandBuffer} —
 * a direct {@code store.addComponent} throws "Store is currently processing!".
 */
public final class MarkerSuppression
{
    private MarkerSuppression() {}

    /** Adds {@code key} to the entity's mark of {@code type}, deferring a bare carrier if absent. */
    public static <M extends Marker & ISuppressibleMarker> void suppress(
        Store<EntityStore> store, CommandBuffer<EntityStore> commands, Ref<EntityStore> entity,
        ComponentType<EntityStore, M> type, Supplier<M> factory, String key)
    {
        M marker = store.getComponent(entity, type);
        if (marker == null)
        {
            // No mark yet: build the carrier, seed the key on it, and defer the structural add.
            marker = factory.get();
            marker.suppressedBy().add(key);
            commands.addComponent(entity, type, marker);
        }
        else
        {
            // Existing mark: mutating its own set is a plain object write, legal mid-processing.
            marker.suppressedBy().add(key);
        }
    }

    /**
     * Removes {@code key} from the entity's mark of {@code type}; when the last key is gone and the
     * mark is nothing but a suppression carrier ({@code dropWhenBare}), the carrier removal is
     * deferred through {@code commands}.
     */
    public static <M extends Marker & ISuppressibleMarker> void unsuppress(
        Store<EntityStore> store, CommandBuffer<EntityStore> commands, Ref<EntityStore> entity,
        ComponentType<EntityStore, M> type, String key, Predicate<M> dropWhenBare)
    {
        M marker = store.getComponent(entity, type);
        if (marker == null) return;
        marker.suppressedBy().remove(key);
        // tryRemove: this runs from a detach callback mid-consume, so the same carrier may already be
        // queued for removal by the command right behind it (e.g. ClearOnDeath sweeping every mark off
        // a corpse). removeComponent would throw on the second one.
        if (marker.suppressedBy().isEmpty() && dropWhenBare.test(marker))
            commands.tryRemoveComponent(entity, type);
    }
}
