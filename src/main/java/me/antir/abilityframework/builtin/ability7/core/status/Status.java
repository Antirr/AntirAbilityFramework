package me.antir.abilityframework.builtin.ability7.core.status;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * A typed status: one component type per status, so the archetype says who wears it and a system can
 * query on it. The other kind is a row in {@code StatusSet}: authored, data-less, cheap to add and drop
 * every hit. Both answer to one name ({@link Statuses}), so content never picks a store.
 *
 * <p>Every method has a default; the minimum status declares only {@code clone()}. A status that can
 * run out on its own implements {@link Lapsing} (usually by extending {@link Held}); one that does not
 * stays until something removes it.
 *
 * <p>Interface rather than base class for the reason {@code IMarker} gave: an intersection bound with
 * {@code Component} does not compile.
 */
public interface Status extends Component<EntityStore>
{
    /**
     * It landed: added to a live entity, arrived with its carrier (spawn, load), or replaced an earlier
     * one of its type. Runs inside a component callback: mutate freely, defer structural changes
     * through {@code commands}.
     */
    default void onAttached(@Nonnull Ref<EntityStore> carrier, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commands) {}

    /**
     * It left: removed, lapsed, replaced, cleared by death, or leaving with its carrier. On the
     * entity-removal route the carrier is invalidated right after this.
     */
    default void onDetached(@Nonnull Ref<EntityStore> carrier, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commands) {}

    /**
     * The carrier respawned and this status survived the death ({@link Statuses.Lifetime#KEEP}). Runs
     * after both of the engine's effect clears, so re-applied effects stick.
     */
    default void onRespawn(@Nonnull Ref<EntityStore> carrier, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commands) {
        onAttached(carrier, store, commands);
    }

    /**
     * What a write puts on an entity that already wears one of this type, called on the incoming
     * instance. Default: the newcomer replaces the old one. Override to merge (a stun keeps the later
     * deadline).
     */
    default Status replacing(@Nullable Status previous) {
        return this;
    }

    /** What {@code Status(Name)} reads while it is worn. */
    default int stacks() {
        return 1;
    }

    /**
     * A status that can run out by itself. The sweep removes it once {@link #lapsed} says so, and every
     * reader asks first, so a status never acts after its moment even before the sweep reaches it.
     */
    interface Lapsing extends Status
    {
        boolean lapsed(@Nonnull ComponentAccessor<EntityStore> access, @Nonnull Ref<EntityStore> carrier, long now);
    }
}
