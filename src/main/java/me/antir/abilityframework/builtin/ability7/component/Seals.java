package me.antir.abilityframework.builtin.ability7.component;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import java.util.Arrays;

/**
 * What a caster's own abilities are sealed against, by source: each row a label mask that is either the only labels
 * that may still cast ({@code only}) or the ones that may not, until a tick (or for good), sparing the ability that
 * placed it. {@code Casts.canCast} refuses with {@code SEALED}. Session-only.
 */
public final class Seals implements Component<EntityStore>
{
    private int[] source = new int[0];
    private long[] mask = new long[0];
    private boolean[] only = new boolean[0];
    private long[] until = new long[0];
    private int[] spares = new int[0];
    private int count;

    /** Places or replaces {@code source}'s row. {@code until} Long.MAX_VALUE = until lifted; {@code spare} an ability index, or -1. */
    public void set(int src, long labels, boolean permit, long untilTick, int spare)
    {
        int i = indexOf(src);
        if (i < 0)
        {
            if (count == source.length)
            {
                int n = Math.max(2, count * 2);
                source = Arrays.copyOf(source, n);
                mask = Arrays.copyOf(mask, n);
                only = Arrays.copyOf(only, n);
                until = Arrays.copyOf(until, n);
                spares = Arrays.copyOf(spares, n);
            }
            i = count++;
        }
        source[i] = src;
        mask[i] = labels;
        only[i] = permit;
        until[i] = untilTick;
        spares[i] = spare;
    }

    /** Lifts {@code source}'s row; whether there was one. */
    public boolean clear(int src)
    {
        int i = indexOf(src);
        if (i < 0) return false;
        removeAt(i);
        return true;
    }

    public boolean isEmpty() {
        return count == 0;
    }

    /** Whether a move carrying {@code tags} of ability {@code ability} is refused now (expired rows drop). */
    public boolean refuses(long tags, int ability, long now)
    {
        for (int i = count - 1; i >= 0; i--)
        {
            if (until[i] <= now)
            {
                removeAt(i);
                continue;
            }
            if (spares[i] >= 0 && spares[i] == ability) continue;
            boolean hit = (tags & mask[i]) != 0L;
            if (only[i] ? !hit : hit) return true;
        }
        return false;
    }

    /** The soonest tick a timed row lifts, or {@link Long#MAX_VALUE}. */
    public long nextLift()
    {
        long soonest = Long.MAX_VALUE;
        for (int i = 0; i < count; i++) soonest = Math.min(soonest, until[i]);
        return soonest;
    }

    private int indexOf(int src)
    {
        for (int i = 0; i < count; i++)
        {
            if (source[i] == src) return i;
        }
        return -1;
    }

    private void removeAt(int i)
    {
        int last = --count;
        source[i] = source[last];
        mask[i] = mask[last];
        only[i] = only[last];
        until[i] = until[last];
        spares[i] = spares[last];
    }

    @Override
    public Component<EntityStore> clone()
    {
        Seals c = new Seals();
        c.source = source.clone();
        c.mask = mask.clone();
        c.only = only.clone();
        c.until = until.clone();
        c.spares = spares.clone();
        c.count = count;
        return c;
    }
}
