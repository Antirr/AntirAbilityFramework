package me.antir.abilityframework.builtin.ability3.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.entity.Frozen;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.Marker.GrippedEntity;
import me.antir.abilityframework.builtin.ability3.component.Marker.PullHold;
import me.antir.abilityframework.builtin.ability3.data.GripOps;

import javax.annotation.Nonnull;

/**
 * Ends a grip whose VICTIM is gone, so a grab can never strand the grabber in the gripping state.
 *
 * <p>A grab is an open-ended {@code Duration: 0} channel on the caster's {@link GripOps#GRIP_LANE Grip}
 * lane, and every teardown a grab has — {@code ReleaseGrip}, the bar hand-back that puts Primary/Secondary
 * back on the melee moves, the victim's effect cleanup — hangs off that channel's {@code OnEnd}. The
 * authored paths that end it (USE-to-release, the throw) all run on the GRABBER, so if the victim leaves
 * the world some other way the channel simply keeps running: the grabber is left holding nothing, with the
 * grab's Throw/Hold still bound to Primary/Secondary and only a manual release able to clear it. The
 * runner sweep does not cover this — it ends the runners of the entity being REMOVED, and the stranded
 * runner belongs to the grabber, who is fine.
 *
 * <p>The holes this closes, none of which the JSON can see:
 * <ul>
 *   <li>the victim DIES while held (killed by the squeeze itself, by a third party, by fall damage);</li>
 *   <li>the victim despawns / logs out / is teleported out of the store;</li>
 *   <li>the GRABBER dies — a player death does not remove the entity, so nothing sweeps its runners, and
 *       the grip channel is deliberately {@code Interruptible: false} so damage cannot break it either;</li>
 *   <li>a throw whose follow window has run out but whose grip channel was never stopped.</li>
 * </ul>
 *
 * <p>Ending the lane rather than just dropping the component is deliberate: the {@code OnEnd} is where the
 * authored cleanup lives, so one {@code stopLane} runs the same teardown a normal release would, whatever
 * a given grab ability authored there. The component is dropped too, for the case where the lane is already
 * gone but the reference outlived it.
 *
 * <p>Archetype-scoped to {@link GrippedEntity}, which exists only while something is actually held — an
 * entity that never grabs is never visited, and a live grab costs a validity check per tick.
 */
public final class GripWatchdogSystem extends EntityTickingSystem<EntityStore>
{
    @Nonnull
    @Override
    public Query<EntityStore> getQuery() {
        return Query.and(GrippedEntity.getComponentType());
    }

    @Override
    public void tick(float deltaTime, int index, @Nonnull ArchetypeChunk<EntityStore> chunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        GrippedEntity grip = chunk.getComponent(index, GrippedEntity.getComponentType());
        if (grip == null) return;
        Ref<EntityStore> grabber = chunk.getReferenceTo(index);

        Ref<EntityStore> victim = grip.entity;
        boolean victimGone = victim == null || !victim.isValid()
            || store.getComponent(victim, DeathComponent.getComponentType()) != null;

        // A thrown victim is deliberately kept referenced after launch so a follow-up move can chase it,
        // so it is NOT stale while that window is open — only once the window has closed (or was never
        // opened) is the reference spent and the channel, if still up, stranded.
        boolean throwSpent = grip.thrown
            && (grip.throwExpireTick <= 0L || store.getExternalData().getWorld().getTick() > grip.throwExpireTick);

        boolean grabberDead = store.getComponent(grabber, DeathComponent.getComponentType()) != null;

        if (!victimGone && !throwSpent && !grabberDead) return;

        // Fires the grip channel's OnEnd — the authored teardown (release + hand the move bar back).
        GripOps.stopLane(store, commandBuffer, grabber, GripOps.GRIP_LANE);

        // The victim's own hold channel is anchored to the cast runner, not the Grip lane, so stopping
        // Grip does not cascade to it (see GripOps). Stop it directly, and undo the hold's two impositions
        // in case its OnEnd never ran — a corpse or a survivor must not be left frozen and pinned.
        if (victim != null && victim.isValid())
        {
            GripOps.stopLane(store, commandBuffer, victim, GripOps.HELD_LANE);
            if (!grip.cling && !grip.thrown)
            {
                commandBuffer.tryRemoveComponent(victim, Frozen.getComponentType());
                commandBuffer.tryRemoveComponent(victim, PullHold.getComponentType());
            }
        }

        grip.entity = null;
        commandBuffer.tryRemoveComponent(grabber, GrippedEntity.getComponentType());
    }
}
