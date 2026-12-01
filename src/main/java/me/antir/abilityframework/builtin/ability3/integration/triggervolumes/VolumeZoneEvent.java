package me.antir.abilityframework.builtin.ability3.integration.triggervolumes;

import com.hypixel.hytale.component.system.EcsEvent;

import java.util.Map;

/**
 * An engine trigger-volume ENTER/EXIT translated onto the entity (via
 * {@link VolumeTriggerBridge}), so learned abilities with an {@code OnVolume} trigger can
 * react through the standard trigger dispatch.
 */
public class VolumeZoneEvent extends EcsEvent
{
    private final boolean entered;
    private final String volumeId;
    private final Map<String, String> tags;

    public VolumeZoneEvent(boolean entered, String volumeId, Map<String, String> tags)
    {
        this.entered = entered;
        this.volumeId = volumeId;
        this.tags = tags;
    }

    public boolean entered() {
        return entered;
    }

    public String volumeId() {
        return volumeId;
    }

    public Map<String, String> tags() {
        return tags;
    }
}
