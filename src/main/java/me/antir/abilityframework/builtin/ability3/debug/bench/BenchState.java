package me.antir.abilityframework.builtin.ability3.debug.bench;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Resource;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;

import java.util.ArrayList;

/**
 * Per-world benchmark state: every entity /aaf bench spawned (so clear never touches
 * gameplay constructs) and the single in-flight compare run. World-thread only, like
 * all framework resources.
 */
public class BenchState implements Resource<EntityStore>
{
    final ArrayList<Ref<EntityStore>> spawned = new ArrayList<>();
    /** Non-null while a compare run (projectile or construct) is in flight; guards against overlapping runs. */
    Object compareRun;

    public static ResourceType<EntityStore, BenchState> getResourceType() {
        return AbilitiesModule.benchStateType();
    }

    void track(Ref<EntityStore> ref)
    {
        spawned.add(ref);
    }

    public int aliveCount()
    {
        int alive = 0;
        for (Ref<EntityStore> ref : spawned) {
            if (ref.isValid()) {
                alive++;
            }
        }
        return alive;
    }

    /**
     * Removes every tracked entity still alive; returns how many were removed. Accessor
     * so it works from commands (Store) and from inside the tick (CommandBuffer alone is
     * safe there — store-level mutation throws "currently processing").
     */
    public int clear(ComponentAccessor<EntityStore> accessor)
    {
        int removed = 0;
        for (Ref<EntityStore> ref : spawned) {
            if (ref.isValid()) {
                accessor.removeEntity(ref, EntityStore.REGISTRY.newHolder(), RemoveReason.REMOVE);
                removed++;
            }
        }
        spawned.clear();
        return removed;
    }

    @Override
    public Resource<EntityStore> clone() {
        return new BenchState();
    }
}
