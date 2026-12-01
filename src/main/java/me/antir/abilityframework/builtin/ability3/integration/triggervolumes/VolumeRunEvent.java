package me.antir.abilityframework.builtin.ability3.integration.triggervolumes;

import com.hypixel.hytale.component.system.EcsEvent;

/** {@link RunActionsEffect}'s hop onto the entity: run this ability's payload inline (forced). */
public class VolumeRunEvent extends EcsEvent
{
    private final String abilityId;

    public VolumeRunEvent(String abilityId) {
        this.abilityId = abilityId;
    }

    public String abilityId() {
        return abilityId;
    }
}
