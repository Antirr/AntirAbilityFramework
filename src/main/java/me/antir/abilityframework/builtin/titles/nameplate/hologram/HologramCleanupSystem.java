package me.antir.abilityframework.builtin.titles.nameplate.hologram;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;

/**
 * Removes nameplate holograms whose owner no longer exists.
 *
 * <p>A hologram is mounted to its owner, so if the owner is removed without the stack being torn
 * down first — a disconnect, a world change, a death that despawns the entity — the hologram would
 * otherwise linger as unreadable floating text with nothing to follow.
 *
 * <p>Cheap because it only ever runs over hologram entities, of which there are a handful per
 * player, and it does nothing at all while owners stay valid.
 */
public final class HologramCleanupSystem extends EntityTickingSystem<EntityStore>
{
    /** How often to sweep the owner registry for stale keys. */
    private static final float PRUNE_INTERVAL_SECONDS = 10f;

    private float sincePrune;

    @Nonnull
    @Override
    public Query<EntityStore> getQuery() {
        return NameplateHologramComponent.getComponentType();
    }

    @Override
    public void tick(float deltaTime, int index, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        this.sincePrune += deltaTime;
        if (this.sincePrune >= PRUNE_INTERVAL_SECONDS)
        {
            this.sincePrune = 0f;
            HologramNameplateRenderer.pruneInvalid();
        }

        NameplateHologramComponent marker =
                archetypeChunk.getComponent(index, NameplateHologramComponent.getComponentType());
        if (marker == null) return;

        Ref<EntityStore> owner = marker.getOwnerRef();
        if (owner != null && owner.isValid()) return;

        commandBuffer.removeEntity(archetypeChunk.getReferenceTo(index), RemoveReason.REMOVE);
    }
}
