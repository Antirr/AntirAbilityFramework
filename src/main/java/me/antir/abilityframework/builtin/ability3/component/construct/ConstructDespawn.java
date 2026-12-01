package me.antir.abilityframework.builtin.ability3.component.construct;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.runtime.Suspension;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ConstructBehavior;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.Sequencer;
import me.antir.abilityframework.builtin.ability3.component.resource.PendingComponents;

/**
 * The one "end this construct early" seam (design doc 8.9): a construct dies of old age through its
 * own lifetime path (Sequencer expiry, Reservoir empty, Barrier collapse clock), but the owner-lost
 * policies end it for an OUTSIDE reason, and a bare {@code removeEntity} is the wrong ending for a
 * construct whose system owns a teardown — a barrier yanked from the store restores its blocks in one
 * frame with no collapse, no OnCollapse hooks in the graceful order, and no clash hand-off.
 *
 * <p>So the request goes to the construct's behaviors first ({@link ConstructBehavior#despawn}): the
 * first one that claims it ends the construct its own way. Nothing claiming it falls through to the
 * generic path — schedule the removal on the pausable Sequencer when a grace period was asked for,
 * otherwise remove now.
 */
public final class ConstructDespawn
{
    private ConstructDespawn() {}

    /**
     * Ends {@code construct} after {@code delaySeconds} (0 = now). Idempotent for the generic path via
     * {@link Construct#despawnArmed}; behaviors guard their own re-entry, since the same construct can
     * be told to go twice (owner death, then the owner's removal).
     */
    public static void despawn(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                               Ref<EntityStore> construct, float delaySeconds)
    {
        if (construct == null || !construct.isValid()) return;
        World world = store.getExternalData().getWorld();
        int delayTicks = delaySeconds > 0.0f ? Math.max(1, Math.round(delaySeconds * world.getTps())) : 0;

        for (ComponentType<EntityStore, ? extends ConstructBehavior> type : BehaviorRegistry.all())
        {
            ConstructBehavior behavior = commandBuffer.getComponent(construct, type);
            if (behavior != null && behavior.despawn(store, commandBuffer, construct, delayTicks)) return;
        }

        if (delayTicks <= 0)
        {
            commandBuffer.removeEntity(construct, RemoveReason.REMOVE);
            return;
        }

        Construct tag = commandBuffer.getComponent(construct, Construct.getComponentType());
        if (tag != null)
        {
            if (tag.despawnArmed) return;
            tag.despawnArmed = true;
        }
        // TIMELINE, the same channel the lifetime expiry rides: a suspended construct's grace
        // period freezes with it instead of burning down while it is paused.
        Sequencer sequencer = PendingComponents.ensure(store, commandBuffer, construct, Sequencer.getComponentType());
        sequencer.schedule(Suspension.TIMELINE, delayTicks,
                (s, commands, self) -> commands.removeEntity(self, RemoveReason.REMOVE));
    }
}
