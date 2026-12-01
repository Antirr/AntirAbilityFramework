package me.antir.abilityframework.builtin.ability3.core.runner;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContextPool;
import me.antir.abilityframework.builtin.ability3.data.CastResult;

/**
 * The shared channel runtime — arm cadence, the OnTick pulse body, and
 * the run-a-list-in-a-wake helper. Used by BOTH channel drivers ({@link TimelineDriver}
 * driving the cast's hoisted ChannelSpec in place, and the spawned side-channel
 * {@code ChannelAction} runner), so channel semantics cannot drift between them.
 */
public final class ChannelRuntime
{
    private ChannelRuntime() {}

    /**
     * Arms the runner's channel cadence: {@code durationTicks <= 0} is endless (until
     * stopped/released), the pulse interval is clamped to one tick, and the interruptible
     * flag is set for the phase.
     */
    public static void arm(Runner runner, long tick, int durationTicks, int intervalTicks, boolean interruptible)
    {
        runner.endTick = durationTicks > 0 ? tick + durationTicks : Long.MAX_VALUE;
        runner.pulseTicks = Math.max(1, intervalTicks);
        runner.nextPulseTick = tick + runner.pulseTicks;
        if (interruptible) runner.flags |= Runner.FLAG_INTERRUPTIBLE;
        else runner.flags &= ~Runner.FLAG_INTERRUPTIBLE;
    }

    /**
     * One channel pulse: run OnTick. A pulse whose body ABORTS — a {@code Cost} it cannot pay,
     * a guard that no longer holds — COMPLETES the channel ({@code endTick = now}), and whatever
     * followed the abort in the list does not run.
     *
     * <p>That rule is what replaced the {@code Upkeep} key: an upkeep is just a {@code Cost} at
     * the head of {@code OnTick}, priced and positioned like any other action, and "can no longer
     * sustain this" stops being a cost-only concept.
     */
    public static void pulse(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                             Ref<EntityStore> owner, Runner runner, ActionList onTick)
    {
        long tick = store.getExternalData().getWorld().getTick();
        AbilityContext ctx = RunnerOps.beginWakeContext(store, commandBuffer, owner, runner, tick);
        AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
        try
        {
            onTick.run(ctx);
            if (ctx.result != CastResult.OK) runner.endTick = tick;
        }
        finally
        {
            pool.release(ctx);
        }
    }

    /** Runs a lifecycle list (OnStart/OnEnd/OnComplete) inside a fresh runner-wake context. */
    public static void runList(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                               Ref<EntityStore> owner, Runner runner, ActionList list)
    {
        if (list == null || list.isEmpty()) return;
        long tick = store.getExternalData().getWorld().getTick();
        AbilityContext ctx = RunnerOps.beginWakeContext(store, commandBuffer, owner, runner, tick);
        AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
        try
        {
            list.run(ctx);
        }
        finally
        {
            pool.release(ctx);
        }
    }
}
