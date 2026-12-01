package me.antir.abilityframework.builtin.ability3.systems.core;

import com.hypixel.hytale.component.*;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.debug.CastTrace;
import me.antir.abilityframework.builtin.ability3.core.AbilityActivator;
import me.antir.abilityframework.builtin.ability3.component.book.AbilitySlots;
import me.antir.abilityframework.builtin.ability3.api.events.runner.QueuedPressEvent;

import javax.annotation.Nonnull;

/**
 * Re-dispatches a buffered press (moves-runners-dispatch design 5.3) through the normal
 * doors. Timeline refs (negative) go through activate — the hint layer re-resolves the
 * combo stage; authored move refs re-enter castMove. Failures drop silently: the buffer
 * is fire-once input feel, not a guarantee.
 */
public class QueuedPressSystem extends EntityEventSystem<EntityStore, QueuedPressEvent>
{
    public QueuedPressSystem()
    {
        super(QueuedPressEvent.class);
    }

    @Override
    public Query<EntityStore> getQuery() {
        // The book alone: an archetype query is an AND, and requiring Construct here meant the
        // re-dispatch could only ever reach constructs — which is to say, never a player, which is
        // the only thing that buffers a press.
        return Archetype.of(AbilitySlots.getComponentType());
    }

    @Override
    public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull QueuedPressEvent event)
    {
        Ref<EntityStore> caster = archetypeChunk.getReferenceTo(entityIdx);

        if (CastTrace.active())
            CastTrace.log(commandBuffer, caster,
                "queued press firing: " + event.abilityId() + (event.moveRef() >= 0 ? "#" + event.moveRef() : ""));
        if (event.moveRef() >= 0)
        {
            AbilityActivator.castMove(store, commandBuffer, caster, event.abilityId(), event.moveRef(),
                null, event.pressOrdinal(), event.chargeSeconds());
        }
        else
        {
            AbilityActivator.activate(store, commandBuffer, caster, event.abilityId(),
                AbilityActivator.Door.MANUAL, event.chargeSeconds(), null, event.forced(), event.pressOrdinal());
        }
    }
}
