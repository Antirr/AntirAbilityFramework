package me.antir.abilityframework.builtin.attributes.bench;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.attributes.components.EntityAttributeMap;
import me.antir.abilityframework.builtin.attributes.data.AttributeModifier;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeValue;

import javax.annotation.Nonnull;

/**
 * The measured workload: each tick, for every bench entity, recompute every attribute's formula
 * (periodic recalc, as an AoE modifier refresh would) and drain its current value a little
 * (drain-over-ticks, as an ability cost would). This runs against the <b>real</b>
 * {@link EntityAttributeMap} components via normal ECS archetype iteration, so the engine's
 * per-system metric captures the true cost of the current storage layout, modifier maps, and all.
 *
 * <p>Only entities carrying {@link AttributeBenchTag} match — real gameplay entities are excluded,
 * and when no bench run is active the query is empty so the system costs ~nothing.
 */
public final class AttributeBenchSweepSystem extends EntityTickingSystem<EntityStore>
{
    /** Blackhole — keeps the JIT from eliminating the read-only parts of the sweep. */
    public static volatile double SINK;

    private static final double DRAIN = 0.1;

    private Query<EntityStore> query;

    @Nonnull
    @Override
    public Query<EntityStore> getQuery()
    {
        if (query == null)
        {
            query = Query.and(EntityAttributeMap.getComponentType(), AttributeBenchTag.getComponentType());
        }
        return query;
    }

    @Override
    public void tick(float dt, int index, @Nonnull ArchetypeChunk<EntityStore> chunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        EntityAttributeMap map = chunk.getComponent(index, EntityAttributeMap.getComponentType());
        if (map == null) return;

        AttributeModifier.ModifierOp[] order = map.getCalculationOrder();
        EntityAttributeValue[] values = map.getValues();
        double sink = 0;
        for (int i = 0; i < values.length; i++)
        {
            EntityAttributeValue v = values[i];
            if (v == null) continue;
            v.recalculate(order);                                  // periodic recalc
            v.setCurrentRaw(Math.max(0.0, v.getValue() - DRAIN));  // drain over ticks
            sink += v.getValue();
        }
        SINK += sink;
    }
}
