package me.antir.abilityframework.builtin.ability.data.unlock;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nullable;

/**
 * What an {@link IRequirement} is handed: an entity and an accessor. Not a cast context (gates are
 * asked outside casts) and knows nothing about abilities, so skill trees, quests and items can reuse
 * requirements. Reused across tests; {@link #begin} re-points it.
 */
public final class RequirementContext
{
    private ComponentAccessor<EntityStore> access;
    private Ref<EntityStore> entity;
    private long tick;

    /**
     * Points this at an entity.
     *
     * @param access the enclosing system's {@code CommandBuffer}, or the {@code Store} outside one
     * @return this
     */
    public RequirementContext begin(ComponentAccessor<EntityStore> access, Ref<EntityStore> entity, long tick)
    {
        this.access = access;
        this.entity = entity;
        this.tick = tick;
        return this;
    }

    public ComponentAccessor<EntityStore> access() {
        return this.access;
    }

    public Ref<EntityStore> entity() {
        return this.entity;
    }

    public long tick() {
        return this.tick;
    }

    /** A component of the entity, or null. */
    @Nullable
    public <T extends Component<EntityStore>> T component(ComponentType<EntityStore, T> type)
    {
        if (this.access == null || this.entity == null || !this.entity.isValid()) return null;
        return this.access.getComponent(this.entity, type);
    }

    public boolean isValid() {
        return this.access != null && this.entity != null && this.entity.isValid();
    }
}
