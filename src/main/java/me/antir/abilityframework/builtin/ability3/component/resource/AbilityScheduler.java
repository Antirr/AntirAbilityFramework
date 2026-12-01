package me.antir.abilityframework.builtin.ability3.component.resource;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Resource;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.core.StoreTask;
import me.antir.abilityframework.builtin.ability3.core.WheelTask;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.function.Predicate;
import java.util.logging.Level;

/**
 * The global timing wheel (design doc 6.3): fire-and-forget time-displaced work, one
 * bucket polled per tick, O(due work). Worlds tick on their own thread, so no
 * synchronization. Ops landing more than a revolution out simply wait in their bucket
 * (one tick-compare per revolution). Pausable / owned timelines do NOT go here — they
 * use the construct Sequencer (design doc 8.3).
 *
 * <p>Two op flavours share the wheel, distinguished per op:
 * <ul>
 *   <li>{@link WheelTask} (<i>buffered</i>) — receives a {@link CommandBuffer}; drained inside a
 *       {@code WorldEventSystem} because a {@code TickingSystem} is handed no buffer.</li>
 *   <li>{@link StoreTask} (<i>direct</i>) — receives only the {@link Store}; drained inline by the
 *       {@code TickingSystem} with no event bounce. Cheaper; use for anything that doesn't need a
 *       shared deferred buffer (see {@link StoreTask}). Mirrors Hytale's TriggerVolume ticking.</li>
 * </ul>
 * The two flavours advance independent tick cursors so the direct pass (in {@code tick()}) and the
 * buffered pass (in the event handler) never step on each other.
 *
 * <p>Ops may carry an optional cancellation {@code key}: {@link #cancel(Object)} /
 * {@link #cancelIf(Predicate)} tombstone every matching pending op so a self-perpetuating loop
 * (auras, interval spawns, block pulses) can be torn down when its owner dies — the trigger-volume
 * pattern. Position-based delayed ops that must survive their actor despawning should, as they
 * already do, capture the position value into the task closure at schedule time rather than reading
 * it back off a possibly-invalid Ref when the op fires.
 */
public class AbilityScheduler implements Resource<EntityStore>
{
    private final HytaleLogger logger = HytaleLogger.forEnclosingClass();
    private static final int WHEEL_BITS = 8;
    private static final int WHEEL_SIZE = 1 << WHEEL_BITS;
    private static final int WHEEL_MASK = WHEEL_SIZE - 1;

    /** One scheduled op. Exactly one of {@code task}/{@code directTask} is set while live; both null = cancelled tombstone. */
    private static final class Op
    {
        long dueTick;
        Object key;
        WheelTask task;
        StoreTask directTask;
    }

    @SuppressWarnings("unchecked")
    private final ArrayList<Op>[] buckets = new ArrayList[WHEEL_SIZE];
    private final ArrayDeque<Op> pool = new ArrayDeque<>();
    private long lastBufferedTick = Long.MIN_VALUE;
    private long lastDirectTick = Long.MIN_VALUE;
    private int pendingBuffered;
    private int pendingDirect;

    public static ResourceType<EntityStore, AbilityScheduler> getResourceType() {
        return AbilitiesModule.schedulerType();
    }

    // ---- buffered (CommandBuffer) scheduling -------------------------------------------------
    /** Schedules a buffered task for an absolute world tick (past/current ticks run next poll). */
    public void schedule(long dueTick, WheelTask task) {
        put(dueTick, null, task, null, true);
    }

    /** Buffered variant carrying a cancellation key (see {@link #cancel(Object)}). */
    public void schedule(long dueTick, Object key, WheelTask task) {
        put(dueTick, key, task, null, true);
    }

    public void scheduleIn(long currentTick, int delayTicks, WheelTask task) {
        schedule(currentTick + Math.max(1, delayTicks), task);
    }

    public void scheduleIn(long currentTick, int delayTicks, Object key, WheelTask task) {
        schedule(currentTick + Math.max(1, delayTicks), key, task);
    }

    // ---- direct (store-only, no CommandBuffer) scheduling ------------------------------------

    /** Schedules a store-direct task for an absolute world tick. Runs inline in the ticking system. */
    public void scheduleDirect(long dueTick, StoreTask task) {
        put(dueTick, null, null, task, false);
    }

    /** Direct variant carrying a cancellation key. */
    public void scheduleDirect(long dueTick, Object key, StoreTask task) {
        put(dueTick, key, null, task, false);
    }

    public void scheduleDirectIn(long currentTick, int delayTicks, StoreTask task) {
        scheduleDirect(currentTick + Math.max(1, delayTicks), task);
    }

    public void scheduleDirectIn(long currentTick, int delayTicks, Object key, StoreTask task) {
        scheduleDirect(currentTick + Math.max(1, delayTicks), key, task);
    }

    private void put(long dueTick, Object key, WheelTask task, StoreTask directTask, boolean buffered)
    {
        Op op = pool.pollFirst();
        if (op == null) op = new Op();
        op.dueTick = dueTick;
        op.key = key;
        op.task = task;
        op.directTask = directTask;
        int index = (int) (dueTick & WHEEL_MASK);
        ArrayList<Op> bucket = buckets[index];
        if (bucket == null)
        {
            bucket = new ArrayList<>(4);
            buckets[index] = bucket;
        }
        bucket.add(op);
        if (buffered) pendingBuffered++;
        else pendingDirect++;
    }

    private void recycle(Op op)
    {
        op.task = null;
        op.directTask = null;
        op.key = null;
        pool.addFirst(op);
    }

    // ---- gates for the per-tick system -------------------------------------------------------

    /** Anything pending at all (either flavour)? */
    public boolean hasPending() {
        return pendingBuffered > 0 || pendingDirect > 0;
    }

    /** Any buffered op pending (drives the world-event bounce)? */
    public boolean hasPendingBuffered() {
        return pendingBuffered > 0;
    }

    /** Any store-direct op pending (drives the inline pass)? */
    public boolean hasPendingDirect() {
        return pendingDirect > 0;
    }

    // ---- cancellation ------------------------------------------------------------------------

    /** Tombstones every pending op whose key {@code equals} this one. Returns the count cancelled. */
    public int cancel(Object key) {
        if (key == null) return 0;
        return cancelMatching(key::equals);
    }

    /** Tombstones every pending op whose (non-null) key matches the predicate. Returns the count. */
    public int cancelIf(Predicate<Object> keyFilter) {
        return cancelMatching(keyFilter);
    }

    /**
     * Marks matching ops dead in place rather than structurally removing them, so cancelling from
     * inside a running task (even one in the bucket being polled) is safe — the tombstones are
     * reclaimed when their bucket is next drained.
     */
    private int cancelMatching(Predicate<Object> keyFilter)
    {
        int cancelled = 0;
        for (ArrayList<Op> bucket : buckets)
        {
            if (bucket == null) continue;
            for (int i = 0, n = bucket.size(); i < n; i++)
            {
                Op op = bucket.get(i);
                if (op.key == null) continue;
                if (op.task == null && op.directTask == null) continue; // already a tombstone
                if (!keyFilter.test(op.key)) continue;
                if (op.task != null) pendingBuffered--;
                else pendingDirect--;
                op.task = null;
                op.directTask = null;
                op.key = null;
                cancelled++;
            }
        }
        return cancelled;
    }

    // ---- polling -----------------------------------------------------------------------------

    /** Runs every due buffered op. Called once per tick from the world-event handler (has a buffer). */
    public void poll(long tick, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer)
    {
        if (lastBufferedTick == Long.MIN_VALUE) lastBufferedTick = tick - 1;
        long from = Math.max(lastBufferedTick + 1, tick - WHEEL_SIZE + 1);
        for (long t = from; t <= tick; t++)
            pollBucket((int) (t & WHEEL_MASK), tick, false, store, commandBuffer);
        lastBufferedTick = tick;
    }

    /** Runs every due store-direct op. Called once per tick inline from the ticking system (no buffer). */
    public void pollDirect(long tick, Store<EntityStore> store)
    {
        if (lastDirectTick == Long.MIN_VALUE) lastDirectTick = tick - 1;
        long from = Math.max(lastDirectTick + 1, tick - WHEEL_SIZE + 1);
        for (long t = from; t <= tick; t++)
            pollBucket((int) (t & WHEEL_MASK), tick, true, store, null);
        lastDirectTick = tick;
    }

    /**
     * Drains one bucket for a single flavour. Ops of the other flavour and not-yet-due ops of this
     * flavour are compacted back in; tombstones are reclaimed. Tasks may schedule new ops mid-run;
     * those append past the snapshot and are kept for a later revolution/poll.
     */
    private void pollBucket(int index, long tick, boolean direct, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer)
    {
        ArrayList<Op> bucket = buckets[index];
        if (bucket == null || bucket.isEmpty()) return;
        int snapshot = bucket.size();
        int keep = 0;
        for (int i = 0; i < snapshot; i++)
        {
            Op op = bucket.get(i);
            if (op.task == null && op.directTask == null)
            {
                recycle(op); // cancelled tombstone
                continue;
            }
            boolean mine = direct ? op.directTask != null : op.task != null;
            if (mine && op.dueTick <= tick)
            {
                if (direct)
                {
                    StoreTask task = op.directTask;
                    pendingDirect--;
                    recycle(op);
                    try { task.run(store, tick); }
                    catch (Exception e) { logger.at(Level.WARNING).withCause(e).log("scheduled direct ability op failed"); }
                }
                else
                {
                    WheelTask task = op.task;
                    pendingBuffered--;
                    recycle(op);
                    try { task.run(store, commandBuffer, tick); }
                    catch (Exception e) { logger.at(Level.WARNING).withCause(e).log("scheduled ability op failed"); }
                }
            }
            else bucket.set(keep++, op);
        }
        int size = bucket.size();
        for (int i = snapshot; i < size; i++)
            bucket.set(keep++, bucket.get(i));
        while (bucket.size() > keep)
            bucket.removeLast();
    }

    @Override
    public Resource<EntityStore> clone()
    {
        return new AbilityScheduler();
    }
}
