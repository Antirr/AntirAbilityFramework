package me.antir.abilityframework.builtin.ability3.systems.construct.projectile;

import com.hypixel.hytale.component.*;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.chunk.section.FluidSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ProjectileBehavior;
import me.antir.abilityframework.builtin.ability3.component.resource.ChunkCache;
import org.joml.Vector3d;

import javax.annotation.Nonnull;

/**
 * Registered immediately before {@link AbilityProjectileSystem}: when parallel ticking
 * is on, resolves (on the world thread, where chunk lookups are legal) every chunk any
 * projectile's swept segment can touch this tick into the {@link ChunkCache}, so the
 * parallel block sweep never calls into the chunk store from a worker. Sequential mode
 * skips per entity at the cost of one volatile read. Always sequential itself.
 */
public class ProjectileChunkPrepSystem extends EntityTickingSystem<EntityStore>
{
    /** Covers hit radius, one tick of gravity, and segment-AABB slop. */
    private static final double MARGIN = 2.0;

    @Override
    public Query<EntityStore> getQuery() {
        return Archetype.of(Construct.getComponentType(), ProjectileBehavior.componentType());
    }

    @Override
    public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                     @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        if (!AbilityProjectileSystem.isParallelTicking()) return;
        ProjectileBehavior projectile = archetypeChunk.getComponent(entityIdx, ProjectileBehavior.componentType());
        if (projectile == null) return;
        Ref<EntityStore> self = archetypeChunk.getReferenceTo(entityIdx);
        TransformComponent transform = commandBuffer.getComponent(self, TransformComponent.getComponentType());
        if (transform == null || projectile.flight == null) return;
        World world = store.getExternalData().getWorld();
        ChunkCache cache = commandBuffer.getResource(ChunkCache.getResourceType());
        cache.beginTick(world.getTick());

        Vector3d position = transform.getPosition();
        Vector3d velocity = projectile.velocity;
        double margin = projectile.flight.hitRadius + MARGIN;
        double toX = position.x + velocity.x * deltaTime;
        double toZ = position.z + velocity.z * deltaTime;
        int minX = (int) Math.floor(Math.min(position.x, toX) - margin);
        int maxX = (int) Math.floor(Math.max(position.x, toX) + margin);
        int minZ = (int) Math.floor(Math.min(position.z, toZ) - margin);
        int maxZ = (int) Math.floor(Math.max(position.z, toZ) + margin);

        for (int cx = minX >> 5; cx <= maxX >> 5; cx++)
            for (int cz = minZ >> 5; cz <= maxZ >> 5; cz++)
            {
                long chunkIndex = ChunkUtil.indexChunk(cx, cz);
                if (!cache.isCached(chunkIndex)) cache.put(chunkIndex, resolve(world, cx, cz));
            }
    }

    /** Snapshots a column's 10 block + fluid sections on the world thread, or null if the chunk is unloaded. */
    private static ChunkCache.Column resolve(World world, int cx, int cz)
    {
        ChunkStore chunkStore = world.getChunkStore();
        Ref<ChunkStore> chunkRef = chunkStore.getChunkReference(ChunkUtil.indexChunk(cx, cz));
        if (chunkRef == null || !chunkRef.isValid()) return null;
        Store<ChunkStore> store = chunkStore.getStore();
        BlockSection[] blocks = new BlockSection[ChunkCache.SECTIONS_PER_COLUMN];
        FluidSection[] fluids = new FluidSection[ChunkCache.SECTIONS_PER_COLUMN];
        for (int cy = 0; cy < ChunkCache.SECTIONS_PER_COLUMN; cy++)
        {
            Ref<ChunkStore> sectionRef = chunkStore.getChunkSectionReference(cx, cy, cz);
            if (sectionRef != null && sectionRef.isValid())
            {
                blocks[cy] = store.getComponent(sectionRef, BlockSection.getComponentType());
                fluids[cy] = store.getComponent(sectionRef, FluidSection.getComponentType());
            }
        }
        return new ChunkCache.Column(blocks, fluids);
    }
}
