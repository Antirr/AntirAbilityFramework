package me.antir.abilityframework.builtin.ability3.systems.construct;

import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.component.runtime.Suspension;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ConstructActions;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.SignalListenerBehavior;
import me.antir.abilityframework.builtin.ability3.api.events.AbilitySignalEvent;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

import javax.annotation.Nonnull;

/**
 * Runs a construct's SignalListener actions when an {@link AbilitySignalEvent} with the matching
 * id lands on it (the construct half of the FireSignal/OnSignal bus — the ability half is
 * {@code TriggerSystems.Signal}). The signal's numeric data is written into the construct's
 * {@link AbilityData} first (verbatim keys), the emitter seeds the target buffer, and the
 * INTERACTIONS suspension channel gates it like OnHitBy.
 */
public class ConstructSignalSystem extends EntityEventSystem<EntityStore, AbilitySignalEvent>
{
    public ConstructSignalSystem()
    {
        super(AbilitySignalEvent.class);
    }

    @Override
    public Query<EntityStore> getQuery() {
        return Archetype.of(Construct.getComponentType(), SignalListenerBehavior.componentType());
    }

    @Override
    public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull AbilitySignalEvent event)
    {
        SignalListenerBehavior listener = chunk.getComponent(entityIdx, SignalListenerBehavior.componentType());
        if (listener == null || listener.program() == null || listener.entries().length == 0) return;

        Ref<EntityStore> construct = chunk.getReferenceTo(entityIdx);
        if (Suspension.isSuspended(commandBuffer, construct, Suspension.INTERACTIONS)) return;

        boolean written = false;
        for (SignalListenerBehavior.Entry subscription : listener.entries())
        {
            if (!event.id.equals(subscription.signalId()) || subscription.actions().isEmpty()) continue;

            if (!written && !event.data.isEmpty())
            {
                written = true;
                AbilityData data = chunk.getComponent(entityIdx, AbilityData.getComponentType());
                if (data != null)
                {
                    for (var entry : event.data.entrySet())
                        data.setNumber(DataKeys.intern(entry.getKey()), entry.getValue());
                }
            }

            Ref<EntityStore> emitter = event.source;
            if (emitter != null && (!emitter.isValid() || AbilityContext.sameEntity(emitter, construct)))
                emitter = null;
            ConstructActions.run(store, commandBuffer, construct, listener.program(), subscription.actions(), emitter);
            if (!construct.isValid()) return;
        }
    }
}
