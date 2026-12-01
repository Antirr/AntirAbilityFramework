package me.antir.abilityframework.builtin.ability3.core.action.world;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.Sequencer;
import me.antir.abilityframework.builtin.ability3.component.runtime.Suspension;
import me.antir.abilityframework.builtin.ability3.core.WheelTask;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.component.resource.AbilityScheduler;

import java.util.function.BooleanSupplier;

/**
 * Re-runs a resumable block pulse every tick until it reports done — via the construct's
 * Sequencer when present (so suspension pauses the spread), else the global timing wheel.
 * Shared by the multi-tick block ops (DestroyBlocks, PlaceBlocks).
 */
final class PulseContinuation
{
    private PulseContinuation() {}

    /** {@code pulse} returns true while work remains. */
    static void schedule(AbilityContext ctx, BooleanSupplier pulse)
    {
        Sequencer sequencer = ctx.commandBuffer.getComponent(ctx.self, Sequencer.getComponentType());
        if (sequencer != null)
        {
            Sequencer.SequencerTask task = new Sequencer.SequencerTask()
            {
                @Override
                public void run(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> construct)
                {
                    if (pulse.getAsBoolean()) sequencer.schedule(Suspension.ACTIONS, 1, this);
                }
            };
            sequencer.schedule(Suspension.ACTIONS, 1, task);
            return;
        }
        AbilityScheduler scheduler = ctx.store.getResource(AbilityScheduler.getResourceType());
        long tick = ctx.tick();
        scheduler.scheduleIn(tick, 1, new WheelTask()
        {
            @Override
            public void run(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, long now)
            {
                if (pulse.getAsBoolean()) scheduler.scheduleIn(now, 1, this);
            }
        });
    }
}
