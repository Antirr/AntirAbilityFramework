package me.antir.abilityframework.builtin.ability3.component.construct.behaviors;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.component.runtime.Suspension;

import javax.annotation.Nonnull;
import java.util.ArrayList;

/**
 * Pausable per-construct timeline (design doc 8.3): ops live in LOCAL time per
 * suspension channel; a suspended channel's clock stops, so pending ops hold position
 * and resume coherently. The one deliberately ticking construct piece — O(constructs
 * with a Sequencer). Session-scoped (constructs do not persist in this phase).
 */
public class Sequencer implements Component<EntityStore>
{
    @FunctionalInterface
    public interface SequencerTask
    {
        void run(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> construct);
    }

    private static final class SeqOp
    {
        int channelIndex;
        long dueLocal;
        long intervalTicks; // 0 = one-shot
        SequencerTask task;
    }

    private final long[] channelTime = new long[Suspension.CHANNEL_COUNT];
    private final ArrayList<SeqOp> ops = new ArrayList<>(4);

    public static ComponentType<EntityStore, Sequencer> getComponentType() {
        return AbilitiesModule.sequencerType();
    }

    /** Schedules a one-shot op delayTicks of channel-local time from now. */
    public void schedule(int channelBit, long delayTicks, SequencerTask task)
    {
        scheduleRepeating(channelBit, delayTicks, 0, task);
    }

    /** Schedules a repeating op (intervalTicks of local time between runs). */
    public void scheduleRepeating(int channelBit, long delayTicks, long intervalTicks, SequencerTask task)
    {
        SeqOp op = new SeqOp();
        op.channelIndex = Integer.numberOfTrailingZeros(channelBit);
        op.dueLocal = channelTime[op.channelIndex] + Math.max(1, delayTicks);
        op.intervalTicks = intervalTicks;
        op.task = task;
        ops.add(op);
    }

    public boolean isEmpty() {
        return ops.isEmpty();
    }

    /** Advances unsuspended channel clocks one tick and runs due ops. */
    public void advance(int suspendedMask, @Nonnull Store<EntityStore> store,
                        @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Ref<EntityStore> construct)
    {
        for (int channel = 0; channel < Suspension.CHANNEL_COUNT; channel++)
            if ((suspendedMask & (1 << channel)) == 0)
                channelTime[channel]++;

        int snapshot = ops.size();
        int keep = 0;
        for (int i = 0; i < snapshot; i++)
        {
            SeqOp op = ops.get(i);
            if (channelTime[op.channelIndex] >= op.dueLocal)
            {
                op.task.run(store, commandBuffer, construct);
                if (op.intervalTicks > 0 && construct.isValid())
                {
                    op.dueLocal += op.intervalTicks;
                    ops.set(keep++, op);
                }
            }
            else ops.set(keep++, op);
        }
        int size = ops.size();
        for (int i = snapshot; i < size; i++) ops.set(keep++, ops.get(i));

        while (ops.size() > keep) ops.removeLast();
    }

    @Override
    public Component<EntityStore> clone()
    {
        // Tasks are entity-bound closures; a copied entity starts with a fresh timeline.
        return new Sequencer();
    }
}
