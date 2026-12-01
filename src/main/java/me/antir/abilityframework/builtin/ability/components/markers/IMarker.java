package me.antir.abilityframework.builtin.ability.components.markers;

import me.antir.abilityframework.builtin.ability.data.marker.MarkerLifetime;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.UUID;

/**
 * The contract every marker shares: a marker is a component, plus placement ownership, expiry and
 * the lifecycle hooks {@code MarkerSystems} drives. Every method has a default, so the minimum
 * marker only declares {@code clone()}.
 *
 * <p>{@code IMarker} extends {@code Component} because the intersection bound
 * {@code <M extends Component<EntityStore> & IMarker>} does not compile (protected
 * {@code Object.clone()}); a single-interface bound lets the marker machinery be generic.
 */
public interface IMarker extends Component<EntityStore>
{
    /** Who placed this marker; null when it has no owner. */
    default UUID markerUuid() {
        return null;
    }

    /**
     * Called by {@code Attach} with the placer's id, since a JSON-placed marker is a clone of a
     * prototype decoded with no caster. No-op unless {@link #markerUuid()} is overridden.
     */
    default void setMarkerUuid(@Nullable UUID owner) {}

    /**
     * Absolute world tick this marker lapses on; 0 = never. Session-scoped, which is why a
     * {@link MarkerLifetime#PERSISTENT} marker gets no expiry sweep.
     */
    default long expiryTick() {
        return 0L;
    }

    default boolean isFrom(UUID owner) {
        return markerUuid() != null && markerUuid().equals(owner);
    }

    default boolean expired(long tick) {
        return expiryTick() > 0L && tick >= expiryTick();
    }

    /**
     * Fired by {@code MarkerSystems.Reactor} when this mark lands, including a persistent mark
     * restored on load. Runs inside a {@code RefChangeSystem} callback: mutate objects freely, but
     * defer structural adds/removes through {@code commands}.
     */
    default void onAttached(@Nonnull Ref<EntityStore> carrier, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commands) {}

    /** Fired by the reactor when this mark leaves an entity: expiry, death-clear or explicit removal. */
    default void onDetached(@Nonnull Ref<EntityStore> carrier, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commands) {}

    /**
     * Fired by {@code MarkerSystems.Respawn} for a mark that survived its carrier's death (so never
     * for {@link MarkerLifetime#CLEAR_ON_DEATH}). Death clears every entity effect twice
     * ({@code DeathSystems.ClearEntityEffects}, {@code RespawnSystems.ClearEntityEffectsRespawnSystem});
     * this runs after both, so re-applied effects stick. Defaults to {@link #onAttached}.
     */
    default void onRespawn(@Nonnull Ref<EntityStore> carrier, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commands) {
        onAttached(carrier, store, commands);
    }

    /**
     * Fired every tick by {@code MarkerSystems.Tick}; only for markers registered with
     * {@link MarkerLifetime#TICK} (in neither preset).
     */
    default void onTick(float deltaTime, @Nonnull Ref<EntityStore> carrier, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commands) {}
}
