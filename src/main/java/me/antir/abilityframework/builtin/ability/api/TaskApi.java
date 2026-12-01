package me.antir.abilityframework.builtin.ability.api;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.StandingWork;
import me.antir.abilityframework.builtin.ability.data.standing.TaskDefs;
import me.antir.abilityframework.builtin.ability.data.standing.TaskRow;
import me.antir.abilityframework.builtin.ability.systems.StandingSystems;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;

/**
 * Host-side reads and cancellation of standing tasks. There is no start method on purpose: start a
 * task by casting the ability that owns it, so its gates and costs apply.
 */
public final class TaskApi
{
    private TaskApi() {}

    /** In arrival order. */
    @Nonnull
    public static List<TaskRow> rows(@Nonnull ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref)
    {
        if (ref == null || !ref.isValid()) return List.of();
        StandingWork work = access.getComponent(ref, StandingWork.getComponentType());
        return work != null ? work.tasks() : List.of();
    }

    /** The row being worked under a task id (not {@code abilityId#Id}), or null. */
    @Nullable
    public static TaskRow head(@Nonnull ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                               @Nullable String id)
    {
        if (ref == null || !ref.isValid()) return null;
        StandingWork work = access.getComponent(ref, StandingWork.getComponentType());
        return work != null ? work.headOfId(id) : null;
    }

    /** Includes the running row. */
    public static int depth(@Nonnull ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                            @Nullable String id)
    {
        if (ref == null || !ref.isValid()) return 0;
        StandingWork work = access.getComponent(ref, StandingWork.getComponentType());
        return work != null ? work.depthOfId(id) : 0;
    }

    /**
     * Cancels queued rows; each runs its ability's {@code OnCancel} with its own carry restored.
     *
     * @param position which row of that key's queue, or negative for all
     * @return how many rows were cancelled
     */
    public static int cancel(@Nonnull ComponentAccessor<EntityStore> access, @Nonnull Ref<EntityStore> ref,
                             @Nonnull String abilityId, @Nonnull String id, int position, long tick, int tps)
    {
        if (!ref.isValid()) return 0;
        StandingWork work = access.getComponent(ref, StandingWork.getComponentType());
        if (work == null) return 0;
        return StandingSystems.cancel(access, ref, work, TaskDefs.key(abilityId, id), position, tick, tps);
    }
}
