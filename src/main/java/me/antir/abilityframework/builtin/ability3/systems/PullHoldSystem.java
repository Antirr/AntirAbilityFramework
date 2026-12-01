package me.antir.abilityframework.builtin.ability3.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.protocol.AnimationSlot;
import com.hypixel.hytale.server.core.entity.AnimationUtils;
import com.hypixel.hytale.server.core.entity.Frozen;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.Marker.PullHold;

import javax.annotation.Nonnull;

/**
 * Auto-releases the entities a {@code Pull} (Hold) gravity well {@code Frozen}. The well re-stamps
 * {@link PullHold#releaseTick} every tick an NPC is captured; once the well stops touching it (it left
 * range or the orb despawned) the stamp is no longer refreshed, and a few ticks later this system
 * unfreezes the entity (its MotionController resumes) and clears the marker. Self-cleaning: the well
 * never has to remember who it froze, and there is no orb-lifecycle teardown hook to miss.
 */
public final class PullHoldSystem extends EntityTickingSystem<EntityStore>
{
    @Nonnull
    @Override
    public Query<EntityStore> getQuery() {
        return Query.and(PullHold.getComponentType());
    }

    @Override
    public void tick(float dt, int index, @Nonnull ArchetypeChunk<EntityStore> chunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        PullHold hold = chunk.getComponent(index, PullHold.getComponentType());
        if (hold == null) return;
        long tick = store.getExternalData().getWorld().getTick();
        if (tick <= hold.releaseTick) return; // still being refreshed by an active well

        Ref<EntityStore> self = chunk.getReferenceTo(index);
        // Pin sessions reset the captive to Idle on capture; clear it so movement clips resume.
        if (hold.pinned && !hold.keepAnim) AnimationUtils.stopAnimation(self, AnimationSlot.Movement, commandBuffer);
        commandBuffer.tryRemoveComponent(self, Frozen.getComponentType());
        commandBuffer.tryRemoveComponent(self, PullHold.getComponentType());
    }
}
