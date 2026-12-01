package me.antir.abilityframework.builtin.ability7.runtime;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import java.util.Arrays;

/**
 * Who a running thing has already hit, and until when it will not hit them again: {@code Select}'s
 * {@code Once}. Kept per owned entity (a slash) or per cast lane (a move), so two slashes of one burst
 * each get their cut where a status on the victim would let only the first through.
 *
 * <p>Keyed by entity index, with the ref kept to tell a reused index apart. Small and linear: a sweep
 * rarely holds more than a handful.
 */
public final class HitMemory
{
    @SuppressWarnings("unchecked")
    private Ref<EntityStore>[] refs = new Ref[4];
    private long[] until = new long[4];
    private int count;

    /** Whether {@code ref} was hit and its refractory has not run out at {@code now}. */
    public boolean struck(Ref<EntityStore> ref, long now)
    {
        for (int i = 0; i < count; i++)
        {
            if (refs[i] == ref || (refs[i] != null && refs[i].getIndex() == ref.getIndex() && refs[i].equals(ref))) return until[i] > now;
        }
        return false;
    }

    /** Remembers a hit until {@code untilTick}; old entries are reused first. */
    public void remember(Ref<EntityStore> ref, long untilTick, long now)
    {
        int free = -1;
        for (int i = 0; i < count; i++)
        {
            if (refs[i] == ref || (refs[i] != null && refs[i].getIndex() == ref.getIndex() && refs[i].equals(ref)))
            {
                until[i] = untilTick;
                return;
            }
            if (free < 0 && (until[i] <= now || refs[i] == null || !refs[i].isValid())) free = i;
        }
        if (free < 0)
        {
            if (count == refs.length)
            {
                refs = Arrays.copyOf(refs, count * 2);
                until = Arrays.copyOf(until, count * 2);
            }
            free = count++;
        }
        refs[free] = ref;
        until[free] = untilTick;
    }

    public void clear()
    {
        Arrays.fill(refs, 0, count, null);
        count = 0;
    }
}
