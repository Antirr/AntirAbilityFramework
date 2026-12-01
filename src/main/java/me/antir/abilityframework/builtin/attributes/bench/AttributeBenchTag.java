package me.antir.abilityframework.builtin.attributes.bench;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.attributes.AttributesModule;

/**
 * Non-serialized marker on entities spawned by {@code /attribute bench real}. The measured sweep
 * system queries {@code EntityAttributeMap + AttributeBenchTag}, so it only touches bench entities
 * and never real gameplay entities (which have {@code EntityAttributeMap} but not this tag).
 */
public class AttributeBenchTag implements Component<EntityStore>
{
    public static ComponentType<EntityStore, AttributeBenchTag> getComponentType() {
        return AttributesModule.get().getAttributeBenchTagType();
    }

    @Override
    public Component<EntityStore> clone()
    {
        var copy = new AttributeBenchTag();
        return copy;
    }
}
