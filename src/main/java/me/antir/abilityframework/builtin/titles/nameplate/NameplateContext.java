package me.antir.abilityframework.builtin.titles.nameplate;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Per-entity context handed to every {@link NameplateContributor} when the
 * {@link NameplateService} recomposes an entity's nameplate.
 *
 * @param store    the entity store the entity lives in (safe for reads on the calling thread)
 * @param ref      the entity being composed for
 * @param isPlayer {@code true} if the entity carries a {@code PlayerRef} (a real player)
 * @param name     the resolved base name (username for players, display name for NPCs);
 *                 never {@code null} but may be empty
 */
public record NameplateContext(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                               boolean isPlayer, @Nonnull String name)
{
    /** Convenience: reads a component off this entity, or {@code null} if absent. */
    @Nullable
    public <T extends com.hypixel.hytale.component.Component<EntityStore>> T component(
            @Nonnull com.hypixel.hytale.component.ComponentType<EntityStore, T> type)
    {
        return store.getComponent(ref, type);
    }
}
