package me.antir.abilityframework.builtin.ability3.integration.triggervolumes;

import com.hypixel.hytale.builtin.triggervolumes.TriggerVolumesPlugin;
import com.hypixel.hytale.builtin.triggervolumes.effect.TriggerEventType;
import com.hypixel.hytale.builtin.triggervolumes.event.TriggerVolumeEvent;
import com.hypixel.hytale.builtin.triggervolumes.manager.TriggerVolumeManager;
import com.hypixel.hytale.builtin.triggervolumes.manager.VolumeEntry;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.event.EventRegistry;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import java.util.Map;

/**
 * Listens to the engine's world-bus {@link TriggerVolumeEvent} (fired on volume ENTER/EXIT
 * only — TICK never reaches the bus) and re-invokes it on the entity as a
 * {@link VolumeZoneEvent}, resolving the volume's raw tags so {@code OnVolume} triggers can
 * match by tag. Marshalled through {@code world.execute} — the bus does not guarantee a
 * world-thread caller.
 */
public final class VolumeTriggerBridge
{
    private VolumeTriggerBridge() {}

    public static void install(EventRegistry registry)
    {
        registry.registerGlobal(TriggerVolumeEvent.class, event ->
        {
            TriggerEventType type = event.getTriggerEventType();
            boolean entered = type == TriggerEventType.ENTER;
            if (!entered && type != TriggerEventType.EXIT) return;
            World world = Universe.get().getWorld(event.getWorldName());
            if (world == null) return;
            Ref<EntityStore> ref = event.getEntityRef();
            String volumeId = event.getVolumeId();
            world.execute(() ->
            {
                if (!ref.isValid()) return;
                Store<EntityStore> store = world.getEntityStore().getStore();
                TriggerVolumeManager manager = store.getResource(TriggerVolumesPlugin.get().getManagerResourceType());
                VolumeEntry volume = manager != null ? manager.getVolumesMap().get(volumeId) : null;
                Map<String, String> tags = volume != null ? volume.getRawTags() : Map.of();
                store.invoke(ref, new VolumeZoneEvent(entered, volumeId, tags));
            });
        });
    }
}
