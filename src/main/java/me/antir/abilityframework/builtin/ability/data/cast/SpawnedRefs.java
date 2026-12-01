package me.antir.abilityframework.builtin.ability.data.cast;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * Everything an ability has out under one group name, in arrival order: what a spawn cap counts and
 * evicts from. The owner keeps the list so the cap never has to walk every construct in the world.
 */
public final class SpawnedRefs implements EntityRefs
{
    private static final long[] NO_LONGS = new long[0];

    @SuppressWarnings("unchecked")
    private static final Ref<EntityStore>[] NO_REFS = new Ref[0];

    private Ref<EntityStore>[] refs = NO_REFS;
    /** Arrival tick per row: defines "oldest" and tells an unborn ref from a dead one. */
    private long[] since = NO_LONGS;
    private int count;

    public void add(@Nullable Ref<EntityStore> entity, long tick)
    {
        if (entity == null) return;

        if (this.count == this.refs.length) grow();
        this.refs[this.count] = entity;
        this.since[this.count] = tick;
        this.count++;
    }

    @Nullable
    @Override
    public Ref<EntityStore> first(long tick)
    {
        prune(tick);
        return this.count > 0 ? this.refs[0] : null;
    }

    @Override
    public int count(long tick)
    {
        prune(tick);
        return this.count;
    }

    @Nullable
    @Override
    public Ref<EntityStore> oldest(long tick)
    {
        prune(tick);

        Ref<EntityStore> oldest = null;
        long earliest = Long.MAX_VALUE;
        for (int i = 0; i < this.count; i++)
        {
            if (this.since[i] >= earliest) continue;
            earliest = this.since[i];
            oldest = this.refs[i];
        }
        return oldest;
    }

    @Override
    public boolean forget(@Nullable Ref<EntityStore> entity)
    {
        if (entity == null) return false;

        boolean dropped = false;
        for (int i = this.count - 1; i >= 0; i--)
        {
            if (this.refs[i] != entity) continue;
            drop(i);
            dropped = true;
        }
        return dropped;
    }

    @Override
    public boolean isEmpty() {
        return this.count == 0;
    }

    /**
     * Drops rows whose entity is gone, sparing any recorded this tick (possibly unborn; pruning them
     * would let a same-tick burst overrun a cap). Iterates backwards because drop swaps in the last row.
     */
    private void prune(long tick)
    {
        for (int i = this.count - 1; i >= 0; i--)
        {
            if (this.since[i] >= tick) continue;
            if (this.refs[i] == null || !this.refs[i].isValid()) drop(i);
        }
    }

    private void drop(int index)
    {
        int last = --this.count;
        this.refs[index] = this.refs[last];
        this.since[index] = this.since[last];
        this.refs[last] = null;
    }

    private void grow()
    {
        int width = Math.max(4, this.refs.length * 2);
        this.refs = Arrays.copyOf(this.refs, width);
        this.since = Arrays.copyOf(this.since, width);
    }

    @Override
    public EntityRefs copy()
    {
        SpawnedRefs copy = new SpawnedRefs();
        copy.refs = this.refs.clone();
        copy.since = this.since.clone();
        copy.count = this.count;
        return copy;
    }
}
