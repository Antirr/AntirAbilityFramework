package me.antir.abilityframework.builtin.ability.data.query;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.item.ItemComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nullable;

/**
 * Whether an entity is a dropped item (carries the engine's {@code ItemComponent}) rather than a body.
 * Sweeps skip drops by default (they would absorb hits, effects and ray occlusion); a query opts in
 * with {@code "Collect": { "Entities": { "Items": true } }}.
 */
public final class Drops
{
    private Drops() {}

    /** False for anything the store cannot answer for. */
    public static boolean isItem(@Nullable ComponentAccessor<EntityStore> store, @Nullable Ref<EntityStore> ref)
    {
        if (store == null || ref == null || !ref.isValid()) return false;
        return store.getComponent(ref, ItemComponent.getComponentType()) != null;
    }
}
