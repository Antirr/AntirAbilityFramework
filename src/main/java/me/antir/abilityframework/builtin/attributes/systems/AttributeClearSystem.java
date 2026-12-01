package me.antir.abilityframework.builtin.attributes.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.attributes.components.EntityAttributeMap;

import javax.annotation.Nonnull;
import java.util.Set;

/**
 * Per-tick system that clears the network-update queue accumulated by
 * {@link EntityAttributeMap}'s mutation methods. Mirrors the engine's
 * {@code EntityStatsSystems.ClearChanges}.
 *
 * <p>Runs AFTER {@link AttributeChangeSystem} so that a future network-flush system (the
 * {@code EntityTrackerUpdate} analogue, not yet implemented because there is no client packet
 * path) can slot between them and consume the queue before it is cleared. Until then this system
 * is what stops {@code selfUpdates}/{@code otherUpdates} from growing unbounded — nothing else
 * calls {@link EntityAttributeMap#clearUpdates()}.
 *
 * <p>Note: pending change records are drained by {@link AttributeChangeSystem} itself, not here.
 */
public final class AttributeClearSystem extends EntityTickingSystem<EntityStore>
{
    private Set<Dependency<EntityStore>> dependencies;

    @Nonnull
    @Override
    public Query<EntityStore> getQuery()
    {
        return EntityAttributeMap.getComponentType();
    }

    @Nonnull
    @Override
    public Set<Dependency<EntityStore>> getDependencies()
    {
        if (dependencies == null)
        {
            dependencies = Set.of(new SystemDependency<>(Order.AFTER, AttributeChangeSystem.class));
        }
        return dependencies;
    }

    @Override
    public boolean isParallel(int archetypeChunkSize, int taskCount)
    {
        return EntityTickingSystem.maybeUseParallel(archetypeChunkSize, taskCount);
    }

    @Override
    public void tick(float dt, int index, @Nonnull ArchetypeChunk<EntityStore> chunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        EntityAttributeMap map = chunk.getComponent(index, EntityAttributeMap.getComponentType());
        if (map != null) map.clearUpdates();
    }
}
