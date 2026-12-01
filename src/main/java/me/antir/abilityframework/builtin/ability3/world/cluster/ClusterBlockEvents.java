package me.antir.abilityframework.builtin.ability3.world.cluster;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.event.events.ecs.BreakBlockEvent;
import com.hypixel.hytale.server.core.event.events.ecs.PlaceBlockEvent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.component.query.Query;
import org.joml.Vector3i;

import javax.annotation.Nonnull;

/**
 * Bridges natural block interaction into anchored clusters (whose blocks are ordinary grid blocks):
 * placing a block face-adjacent to a cluster member auto-joins the new cell into that cluster, and
 * breaking a member (survival or creative — the engine's own break flow keeps working untouched)
 * removes it from the set and schedules a support/split check for the next tick, once the grid
 * write has actually landed. Neither event is cancelled or altered.
 */
public final class ClusterBlockEvents
{
    private ClusterBlockEvents()
    {
    }

    /** Auto-join: a block placed touching an anchored cluster becomes part of it. */
    public static final class PlaceSystem extends EntityEventSystem<EntityStore, PlaceBlockEvent>
    {
        public PlaceSystem()
        {
            super(PlaceBlockEvent.class);
        }

        @Override
        public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull PlaceBlockEvent event)
        {
            if (event.isCancelled()) return;
            Vector3i cell = event.getTargetBlock();
            Clusters.ClusterHit neighbour = Clusters.anchoredNeighbour(cell.x, cell.y, cell.z);
            if (neighbour != null) Clusters.join(neighbour.cluster(), neighbour.packedLocal());
        }

        @Override
        public Query<EntityStore> getQuery() {
            return PlayerRef.getComponentType();
        }
    }

    /** Natural breaking: a broken member leaves the cluster; unsupported pieces fall next tick. */
    public static final class BreakSystem extends EntityEventSystem<EntityStore, BreakBlockEvent>
    {
        public BreakSystem()
        {
            super(BreakBlockEvent.class);
        }

        @Override
        public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull BreakBlockEvent event)
        {
            if (event.isCancelled()) return;
            Vector3i cell = event.getTargetBlock();
            Clusters.ClusterHit owner = Clusters.anchoredOwner(cell.x, cell.y, cell.z);
            if (owner != null) Clusters.leave(owner.cluster(), owner.packedLocal());
        }

        @Override
        public Query<EntityStore> getQuery() {
            return PlayerRef.getComponentType();
        }
    }
}
