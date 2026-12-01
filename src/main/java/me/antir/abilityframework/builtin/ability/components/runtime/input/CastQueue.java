package me.antir.abilityframework.builtin.ability.components.runtime.input;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Resource;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.data.cast.CastPress;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Presses waiting for the next Gather stage. An interaction runs under the processing lock and
 * cannot attach anything, and queueing keeps one resolution path for every
 * {@link me.antir.abilityframework.builtin.ability.data.cast.CastSource}, at one tick of latency.
 *
 * <p>Enqueue and drain both run on this store's world thread, so plain reused lists suffice.
 */
public final class CastQueue implements Resource<EntityStore>
{
    private final List<CastPress> presses = new ArrayList<>();
    /** Reused by {@link #drain()}. */
    private final List<CastPress> draining = new ArrayList<>();

    @Nullable
    public static ResourceType<EntityStore, CastQueue> getResourceType()
    {
        AbilityModule module = AbilityModule.get();
        return module != null ? module.getCastQueueResourceType() : null;
    }

    /** A no-op when the framework is not registered (test harness). */
    public static void press(ComponentAccessor<EntityStore> access, CastPress press)
    {
        if (press == null) return;
        ResourceType<EntityStore, CastQueue> type = getResourceType();
        if (type == null) return;
        access.getResource(type).presses.add(press);
    }

    public boolean isEmpty() {
        return this.presses.isEmpty();
    }

    /** Empties the queue. The returned list is owned by this resource and valid until the next drain. */
    public List<CastPress> drain()
    {
        this.draining.clear();
        if (this.presses.isEmpty()) return this.draining;

        this.draining.addAll(this.presses);
        this.presses.clear();
        return this.draining;
    }

    @Override
    public Resource<EntityStore> clone() {
        return new CastQueue();
    }
}
