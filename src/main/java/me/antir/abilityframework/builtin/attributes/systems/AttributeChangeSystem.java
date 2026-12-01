package me.antir.abilityframework.builtin.attributes.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.ints.Int2DoubleMap;
import me.antir.abilityframework.builtin.attributes.api.AttributeService;
import me.antir.abilityframework.builtin.attributes.components.EntityAttributeMap;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;
import me.antir.abilityframework.builtin.attributes.api.events.AttributeChangedEvent;

import javax.annotation.Nonnull;

/**
 * Per-tick system that dispatches {@link AttributeChangedEvent} for every attribute whose
 * effective value changed since the last tick. This is the <b>only</b> place change events are
 * fired — mutations (whether through {@link AttributeService} or directly
 * against the component) merely record a pending change on
 * {@link EntityAttributeMap#getPendingChanges()}, so event dispatch is fully decoupled from how
 * the mutation happened.
 *
 * <p>Mirrors the engine's {@code EntityStatsSystems.Changes}. Runs single-threaded
 * ({@link #isParallel} → {@code false}) because event handlers may mutate arbitrary state.
 *
 * <p>The pending map is <em>drained</em> here (snapshot → clear → fire) rather than left for the
 * clear system: event handlers fire synchronously via {@code store.invoke} and may re-mutate
 * attributes, which would otherwise corrupt the map mid-iteration or drop the reentrant change.
 * Re-mutations during dispatch simply re-populate the map and fire next tick.
 */
public final class AttributeChangeSystem extends EntityTickingSystem<EntityStore>
{
    private int[]    indexBuffer = new int[16];
    private double[] oldBuffer   = new double[16];

    @Nonnull
    @Override
    public Query<EntityStore> getQuery()
    {
        return EntityAttributeMap.getComponentType();
    }

    @Override
    public boolean isParallel(int archetypeChunkSize, int taskCount)
    {
        return false;
    }

    @Override
    public void tick(float dt, int index, @Nonnull ArchetypeChunk<EntityStore> chunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        EntityAttributeMap map = chunk.getComponent(index, EntityAttributeMap.getComponentType());
        if (map == null || !map.hasPendingChanges()) return;

        // Snapshot the changed indices + their pre-change values, then clear, so reentrant
        // mutations from event handlers are captured for the next tick instead of corrupting
        // this iteration.
        Int2DoubleMap pending = map.getPendingChanges();
        int count = pending.size();
        if (indexBuffer.length < count)
        {
            indexBuffer = new int[count];
            oldBuffer   = new double[count];
        }
        int i = 0;
        for (Int2DoubleMap.Entry e : pending.int2DoubleEntrySet())
        {
            indexBuffer[i] = e.getIntKey();
            oldBuffer[i]   = e.getDoubleValue();
            i++;
        }
        map.clearPendingChanges();

        Ref<EntityStore> ref = chunk.getReferenceTo(index);
        for (int j = 0; j < count; j++)
        {
            int idx = indexBuffer[j];
            double oldValue = oldBuffer[j];
            double newValue = map.getValue(idx);
            if (newValue == oldValue) continue; // net-zero over the tick

            EntityAttributeType type = EntityAttributeType.get(idx);
            // The buffer, not the store: this runs inside the tick's processing lock, and
            // Store.invoke drains a buffer of its own on the way out — which any handler that
            // queues a component write turns into "Store is currently processing!".
            commandBuffer.invoke(ref, new AttributeChangedEvent(idx, type != null ? type.getId() : null, oldValue, newValue));
        }
    }
}
