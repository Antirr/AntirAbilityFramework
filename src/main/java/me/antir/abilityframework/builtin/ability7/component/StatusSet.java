package me.antir.abilityframework.builtin.ability7.component;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import java.util.Arrays;

/**
 * Cross-entity flags on anything targetable (D9): small arrays of {@code (statusId, stacks,
 * expireTick)}. {@code SureHit}, {@code Blue_Attuned}. Native EntityEffects are for when the client
 * should show an icon; this is for when only gameplay cares.
 *
 * <p>A status may also lose one stack every {@code decay} ticks (a meter that wears off a stack at a
 * time, like burnout). The loss is worked out when the status is read or written, so a decaying
 * status costs nothing while nobody looks at it. Adding stacks restarts the decay clock.
 */
public final class StatusSet implements Component<EntityStore>
{
    private int[] ids = new int[4];
    private int[] stacks = new int[4];
    private long[] expire = new long[4];
    /** Ticks per stack lost; 0 = no decay. */
    private long[] decay = new long[4];
    /** When the decay clock last started (or last took a stack). */
    private long[] decayFrom = new long[4];
    private int count;

    public int stacks(int id, long now)
    {
        for (int i = 0; i < count; i++)
        {
            if (ids[i] == id) return expire[i] > now ? Math.max(0, stacks[i] - lost(i, now)) : 0;
        }
        return 0;
    }

    /** @param add stacks to add (negative removes); {@link Integer#MIN_VALUE} clears */
    public void apply(int id, int add, long expireTick) {
        apply(id, add, expireTick, 0L, 0L);
    }

    /**
     * @param add        stacks to add (negative removes); {@link Integer#MIN_VALUE} clears
     * @param decayTicks ticks per stack lost from now on; 0 keeps whatever decay the status had
     */
    public void apply(int id, int add, long expireTick, long decayTicks, long now)
    {
        for (int i = 0; i < count; i++)
        {
            if (ids[i] != id) continue;
            settle(i, now);
            int s = add == Integer.MIN_VALUE ? 0 : stacks[i] + add;
            if (s <= 0)
            {
                removeAt(i);
                return;
            }
            stacks[i] = s;
            // Spending a stack (a mark's use) leaves its clock alone; only adding can extend it.
            if (add > 0) expire[i] = Math.max(expire[i], expireTick);
            if (decayTicks > 0L) decay[i] = decayTicks;
            if (add > 0) decayFrom[i] = now;
            return;
        }
        if (add <= 0) return;
        if (count == ids.length)
        {
            int n = count * 2;
            ids = Arrays.copyOf(ids, n);
            stacks = Arrays.copyOf(stacks, n);
            expire = Arrays.copyOf(expire, n);
            decay = Arrays.copyOf(decay, n);
            decayFrom = Arrays.copyOf(decayFrom, n);
        }
        ids[count] = id;
        stacks[count] = add;
        expire[count] = expireTick;
        decay[count] = Math.max(0L, decayTicks);
        decayFrom[count] = now;
        count++;
    }

    public void sweep(long now)
    {
        for (int i = count - 1; i >= 0; i--)
        {
            settle(i, now);
            if (expire[i] <= now || stacks[i] <= 0) removeAt(i);
        }
    }

    public boolean isEmpty() {
        return count == 0;
    }

    private int lost(int i, long now) {
        return decay[i] <= 0L || now <= decayFrom[i] ? 0 : (int) Math.min(Integer.MAX_VALUE, (now - decayFrom[i]) / decay[i]);
    }

    /** Takes the stacks decay has cost so far, keeping the part-way progress toward the next one. */
    private void settle(int i, long now)
    {
        int lost = lost(i, now);
        if (lost <= 0) return;
        stacks[i] -= lost;
        decayFrom[i] += lost * decay[i];
    }

    private void removeAt(int i)
    {
        count--;
        ids[i] = ids[count];
        stacks[i] = stacks[count];
        expire[i] = expire[count];
        decay[i] = decay[count];
        decayFrom[i] = decayFrom[count];
    }

    @Override
    public Component<EntityStore> clone()
    {
        StatusSet c = new StatusSet();
        c.ids = ids.clone();
        c.stacks = stacks.clone();
        c.expire = expire.clone();
        c.decay = decay.clone();
        c.decayFrom = decayFrom.clone();
        c.count = count;
        return c;
    }
}
