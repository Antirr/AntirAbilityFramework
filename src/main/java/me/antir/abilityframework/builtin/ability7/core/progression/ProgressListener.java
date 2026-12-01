package me.antir.abilityframework.builtin.ability7.core.progression;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

/**
 * A host's ear on progression ({@link Progression#listen}). Every method is defaulted. Called on the
 * world thread, possibly inside a tick: {@code access} is then a command buffer, so structural writes
 * go through it, never through {@code store}.
 */
public interface ProgressListener
{
    /** First learned (not on a rejoin, which loads it). */
    default void learned(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId, int level) {}

    default void experience(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId, float amount) {}

    /** Once per raise, however many levels it crossed; after the ability's own OnLevelUp hooks. */
    default void levelUp(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId, int from, int to) {}

    /** A sighting counted; {@code total} is the count now held. */
    default void witnessed(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId, int total) {}

    default void triggered(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String trigger) {}
}
