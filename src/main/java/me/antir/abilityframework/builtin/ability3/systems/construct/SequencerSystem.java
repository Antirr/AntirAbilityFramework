package me.antir.abilityframework.builtin.ability3.systems.construct;

import com.hypixel.hytale.component.*;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.Sequencer;
import me.antir.abilityframework.builtin.ability3.component.runtime.Suspension;

import javax.annotation.Nonnull;

/**
 * Advances per-construct timelines (design doc 6.4/8.3). Queries Sequencer chunks, so
 * only constructs that actually own time-displaced work tick. The suspension mask is
 * one component read + int test per construct.
 */
public class SequencerSystem extends EntityTickingSystem<EntityStore>
{
    @Override
    public Query<EntityStore> getQuery() {
        return Archetype.of(Construct.getComponentType(), Sequencer.getComponentType());
    }

    @Override
    public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        Sequencer sequencer = archetypeChunk.getComponent(entityIdx, Sequencer.getComponentType());
        Ref<EntityStore> constructRef = archetypeChunk.getReferenceTo(entityIdx);
        Suspension suspension = archetypeChunk.getComponent(entityIdx, Suspension.getComponentType());
        sequencer.advance(suspension != null ? suspension.mask() : 0, store, commandBuffer, constructRef);
    }
}
