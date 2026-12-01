package me.antir.abilityframework.builtin.ability3.component.Marker;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import java.util.UUID;

/**
 * The contract every marker shares — placement ownership and expiry, plus the derived
 * predicates ({@link #isFrom}, {@link #expired}) as defaults so any implementer gets them for
 * free. Deliberately NOT a {@link com.hypixel.hytale.component.Component}: a marker's identity
 * (who placed it, when it lapses) is plain data. Component-ness comes from the abstract
 * {@link Marker} base (which also holds the fields) — abstract and never itself registered,
 * so no registered component type is ever inherited; each concrete mark registers its OWN
 * column through {@link MarkerRegistry}.
 *
 * <p>A marker that must extend a different base can implement {@code IMarker} directly and
 * supply the two accessors itself, but the marker machinery ({@link MarkerRegistry},
 * {@code MarkerSystems}) types over {@code Marker}.
 */
public interface IMarker
{
    /** Who placed this marker (null = none). */
    UUID markerUuid();

    /** Tick the marker lapses; 0 = no expiry. */
    long expiryTick();

    /** Whether this marker was placed by the given owner. */
    default boolean isFrom(UUID owner) {
        return markerUuid() != null && markerUuid().equals(owner);
    }

    default boolean expired(long tick) {
        return expiryTick() > 0 && tick >= expiryTick();
    }

    /**
     * Fired by the generic {@code MarkerSystems.Reactor} when this mark lands on an entity.
     * Runs inside a {@code RefChangeSystem} callback (store PROCESSING): mutate existing
     * objects freely, but defer structural component adds/removes through {@code commands}
     * (see {@link MarkerSuppression}).
     */
    default void onAttached(Ref<EntityStore> carrier, Store<EntityStore> store, CommandBuffer<EntityStore> commands) {}

    /** Fired by the reactor when this mark leaves an entity — expiry sweep, death-clear or explicit removal. */
    default void onDetached(Ref<EntityStore> carrier, Store<EntityStore> store, CommandBuffer<EntityStore> commands) {}
}
