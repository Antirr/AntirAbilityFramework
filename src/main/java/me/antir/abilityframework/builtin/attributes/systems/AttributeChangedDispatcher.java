package me.antir.abilityframework.builtin.attributes.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import me.antir.abilityframework.builtin.attributes.components.EntityAttributeMap;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;
import me.antir.abilityframework.builtin.attributes.api.events.AttributeChangedEvent;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Routes {@link AttributeChangedEvent} to per-attribute listeners using integer type indices
 * for O(1) dispatch with no string hashing.
 *
 * <p>Extend this class and register listeners in the constructor:
 * <pre>{@code
 * public class MyListeners extends AttributeChangedDispatcher {
 *     public MyListeners() {
 *         register(MyAttributes.HEALTH, this::onHealthChanged);
 *         register(MyAttributes.SPEED,  this::onSpeedChanged);
 *     }
 * }
 * }</pre>
 *
 * <p>Call {@code MyAttributes.update()} before registering so the indices are resolved.
 * Register with {@code entityRegistry.registerSystem(new MyListeners())}.
 */
public abstract class AttributeChangedDispatcher extends EntityEventSystem<EntityStore, AttributeChangedEvent>
{
    @FunctionalInterface
    public interface Listener
    {
        void onChange(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull AttributeChangedEvent event);
    }

    private final Int2ObjectOpenHashMap<List<Listener>> listeners = new Int2ObjectOpenHashMap<>();

    protected AttributeChangedDispatcher()
    {
        super(AttributeChangedEvent.class);
    }

    /** Registers a listener for the attribute at {@code typeIndex}. */
    protected final void register(int typeIndex, @Nonnull Listener listener)
    {
        listeners.computeIfAbsent(typeIndex, k -> new ArrayList<>()).add(listener);
    }

    /** Convenience overload — resolves the type name to an index via the asset map. */
    protected final void register(@Nonnull String typeId, @Nonnull Listener listener)
    {
        int idx = EntityAttributeType.getIndex(typeId);
        if (idx < 0) return;
        register(idx, listener);
    }

    @Nullable
    @Override
    public Query<EntityStore> getQuery() {
        return EntityAttributeMap.getComponentType();
    }

    @Override
    public final void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                             @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull AttributeChangedEvent event)
    {
        List<Listener> list = listeners.get(event.typeIndex);
        if (list == null) return;

        Ref<EntityStore> ref = chunk.getReferenceTo(index);
        for (Listener listener : list) listener.onChange(ref, store, commandBuffer, event);
    }
}
