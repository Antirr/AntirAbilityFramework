package me.antir.abilityframework.builtin.attributes.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import me.antir.abilityframework.builtin.attributes.api.AttributeService;
import me.antir.abilityframework.builtin.attributes.components.EntityAttributeMap;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;
import me.antir.abilityframework.builtin.attributes.api.events.AttributeBaseChangedEvent;
import me.antir.abilityframework.builtin.attributes.api.events.AttributeModifierEvent;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Opt-in cancel channel for attribute mutations. {@link AttributeService}
 * fires the cancellable pre-events {@link AttributeBaseChangedEvent} /
 * {@link AttributeModifierEvent} <em>before</em> applying a base or modifier change — but only
 * when a veto listener is actually registered, so the common no-listener case pays zero
 * allocation or {@code store.invoke} overhead on the hot path.
 *
 * <p>Extend {@link ForBase} or {@link ForModifier} and register int-keyed listeners in the
 * constructor (mirrors {@link AttributeChangedDispatcher}), then register the system with the
 * entity registry. Registering a listener flips the corresponding gate so the service starts
 * firing that event.
 *
 * <p>If you instead write a raw {@code EntityEventSystem} for a veto event, call
 * {@link #markBaseListener()} / {@link #markModifierListener()} once so the service knows to fire.
 */
public final class AttributeVetoDispatcher
{
    private static int baseListeners;
    private static int modifierListeners;

    private AttributeVetoDispatcher() {}

    /** Whether any base-change veto listener is registered (gates the service's pre-event fire). */
    public static boolean baseVetoActive() { return baseListeners > 0; }

    /** Whether any modifier veto listener is registered (gates the service's pre-event fire). */
    public static boolean modifierVetoActive() { return modifierListeners > 0; }

    /** Manually flip the base-veto gate (for consumers not using {@link ForBase}). */
    public static void markBaseListener() { baseListeners++; }

    /** Manually flip the modifier-veto gate (for consumers not using {@link ForModifier}). */
    public static void markModifierListener() { modifierListeners++; }

    // ── Base-change veto dispatcher ───────────────────────────────────────────
    public abstract static class ForBase extends EntityEventSystem<EntityStore, AttributeBaseChangedEvent>
    {
        @FunctionalInterface
        public interface Listener
        {
            void onBaseChange(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store,
                              @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull AttributeBaseChangedEvent event);
        }

        private final Int2ObjectOpenHashMap<List<Listener>> listeners = new Int2ObjectOpenHashMap<>();

        protected ForBase() { super(AttributeBaseChangedEvent.class); }

        protected final void register(int typeIndex, @Nonnull Listener listener)
        {
            listeners.computeIfAbsent(typeIndex, k -> new ArrayList<>()).add(listener);
            baseListeners++;
        }

        protected final void register(@Nonnull String typeId, @Nonnull Listener listener)
        {
            int idx = EntityAttributeType.getIndex(typeId);
            if (idx < 0) return;
            register(idx, listener);
        }

        @Nullable
        @Override
        public Query<EntityStore> getQuery() { return EntityAttributeMap.getComponentType(); }

        @Override
        public final void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                                 @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull AttributeBaseChangedEvent event)
        {
            List<Listener> list = listeners.get(event.typeIndex);
            if (list == null) return;
            Ref<EntityStore> ref = chunk.getReferenceTo(index);
            for (Listener listener : list) listener.onBaseChange(ref, store, commandBuffer, event);
        }
    }

    // ── Modifier veto dispatcher ──────────────────────────────────────────────
    public abstract static class ForModifier extends EntityEventSystem<EntityStore, AttributeModifierEvent>
    {
        @FunctionalInterface
        public interface Listener
        {
            void onModifier(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store,
                            @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull AttributeModifierEvent event);
        }

        private final Int2ObjectOpenHashMap<List<Listener>> listeners = new Int2ObjectOpenHashMap<>();

        protected ForModifier() { super(AttributeModifierEvent.class); }

        protected final void register(int typeIndex, @Nonnull Listener listener)
        {
            listeners.computeIfAbsent(typeIndex, k -> new ArrayList<>()).add(listener);
            modifierListeners++;
        }

        protected final void register(@Nonnull String typeId, @Nonnull Listener listener)
        {
            int idx = EntityAttributeType.getIndex(typeId);
            if (idx < 0) return;
            register(idx, listener);
        }

        @Nullable
        @Override
        public Query<EntityStore> getQuery() { return EntityAttributeMap.getComponentType(); }

        @Override
        public final void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                                 @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull AttributeModifierEvent event)
        {
            List<Listener> list = listeners.get(event.typeIndex);
            if (list == null) return;
            Ref<EntityStore> ref = chunk.getReferenceTo(index);
            for (Listener listener : list) listener.onModifier(ref, store, commandBuffer, event);
        }
    }
}
