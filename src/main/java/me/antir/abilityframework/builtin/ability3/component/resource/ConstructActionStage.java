package me.antir.abilityframework.builtin.ability3.component.resource;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Resource;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ConstructActions;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import org.joml.Vector4d;

import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Per-world staging queue for construct action lists under parallel ticking. When a construct system
 * (AreaSystem, AbilityProjectileSystem) runs on the ForkJoinPool, its action lists cannot execute
 * inline: they mutate other entities and pull from the per-world (unsynchronized) context pool.
 * Workers stage the invocation here and a drain system — registered immediately after the staging
 * system, so parallel mode runs the actions at the same spot in the tick that sequential mode does —
 * executes them on the world thread in the same tick. The queue is empty and untouched in
 * sequential mode.
 *
 * <p>One queue serves every stager. Two drain systems poll it (the engine keys system registration
 * by class, so a shared drain still needs one instance per registration point), and each simply
 * empties whatever was staged since the last one ran.
 */
public class ConstructActionStage implements Resource<EntityStore>
{
    private final ConcurrentLinkedQueue<Staged> queue = new ConcurrentLinkedQueue<>();

    public static ResourceType<EntityStore, ConstructActionStage> getResourceType() {
        return AbilitiesModule.constructActionStageType();
    }

    /**
     * Safe from any worker thread. Pass EITHER a single seed target or a targets list; a staged list
     * is owned by the stage (never a live scratch buffer).
     */
    public void stage(Ref<EntityStore> self, AbilityProgram program, ActionList list,
                      Ref<EntityStore> target, List<Ref<EntityStore>> targets)
    {
        queue.add(new Staged(self, program, list, target, targets, null, false));
    }

    /**
     * A hit-driven list (a projectile's OnHitEntity/OnHitBlock): {@code hitLocation} is COPIED, never
     * aliased — the sweep hands over its per-thread scratch vector. {@code removeAfter} despawns the
     * construct once the list has run, which is how a Despawn-on-hit projectile bursts.
     */
    public void stageHit(Ref<EntityStore> self, AbilityProgram program, ActionList list,
                         Ref<EntityStore> target, Vector4d hitLocation, boolean removeAfter)
    {
        queue.add(new Staged(self, program, list, target, null,
            hitLocation != null ? new Vector4d(hitLocation) : null, removeAfter));
    }

    public Staged poll() {
        return queue.poll();
    }

    public boolean isEmpty() {
        return queue.isEmpty();
    }

    /**
     * Runs everything staged so far on the world thread. Shared by both drain systems so the
     * execution semantics (targets vs hit vs plain, and the post-run despawn) live in one place.
     */
    public static void drain(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, ConstructActionStage stage)
    {
        for (Staged staged; (staged = stage.poll()) != null; )
        {
            Ref<EntityStore> self = staged.self();
            if (!self.isValid()) continue;
            if (staged.targets() != null)
                ConstructActions.runWithTargets(store, commandBuffer, self, staged.program(), staged.list(), staged.targets());
            else if (staged.hitLocation() != null)
                ConstructActions.runWithHit(store, commandBuffer, self, staged.program(), staged.list(), staged.target(), staged.hitLocation());
            else ConstructActions.run(store, commandBuffer, self, staged.program(), staged.list(), staged.target());

            if (staged.removeAfter() && self.isValid()) commandBuffer.removeEntity(self, RemoveReason.REMOVE);
        }
    }

    @Override
    public Resource<EntityStore> clone()
    {
        return new ConstructActionStage();
    }

    public record Staged(Ref<EntityStore> self, AbilityProgram program, ActionList list,
                         Ref<EntityStore> target, List<Ref<EntityStore>> targets,
                         Vector4d hitLocation, boolean removeAfter) {}
}
