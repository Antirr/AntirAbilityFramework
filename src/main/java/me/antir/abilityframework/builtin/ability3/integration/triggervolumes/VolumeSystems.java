package me.antir.abilityframework.builtin.ability3.integration.triggervolumes;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.book.AbilitySlots;
import me.antir.abilityframework.builtin.ability3.core.AbilityActivator;
import me.antir.abilityframework.builtin.ability3.core.triggers.TriggerFamily;
import me.antir.abilityframework.builtin.ability3.core.triggers.OnVolumeTrigger;

import javax.annotation.Nonnull;

/** The entity-event halves of the trigger-volume bridge (the effects only hold a Store). */
public final class VolumeSystems
{
    private VolumeSystems() {}

    /**
     * {@code AafRunActions}: run the named ability's gate + payload inline on the entity
     * (the fork path, forced) — no book, lane, windup or channel involved; any entity with
     * a transform qualifies.
     */
    public static final class RunSystem extends EntityEventSystem<EntityStore, VolumeRunEvent>
    {
        public RunSystem()
        {
            super(VolumeRunEvent.class);
        }

        @Override
        public Query<EntityStore> getQuery() {
            return TransformComponent.getComponentType();
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull VolumeRunEvent event)
        {
            Ref<EntityStore> entity = archetypeChunk.getReferenceTo(entityIdx);
            AbilityActivator.activateFork(store, commandBuffer, entity, event.abilityId(), true);
        }
    }

    /**
     * {@code OnVolume} dispatch: a volume ENTER/EXIT reached this entity — fire any learned
     * ability whose {@code OnVolume} trigger matches (the standard one-AND bit gate).
     */
    public static final class ZoneTriggerSystem extends EntityEventSystem<EntityStore, VolumeZoneEvent>
    {
        public ZoneTriggerSystem()
        {
            super(VolumeZoneEvent.class);
        }

        @Override
        public Query<EntityStore> getQuery() {
            return AbilitySlots.getComponentType();
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull VolumeZoneEvent event)
        {
            Ref<EntityStore> owner = archetypeChunk.getReferenceTo(entityIdx);
            AbilityActivator.fireTrigger(store, commandBuffer, owner, TriggerFamily.ON_VOLUME,
                new OnVolumeTrigger.Volume(event.volumeId(), event.tags(), event.entered()), null, null);
        }
    }
}
