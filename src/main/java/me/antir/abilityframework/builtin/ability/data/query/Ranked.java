package me.antir.abilityframework.builtin.ability.data.query;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

/**
 * The best N of what a sweep offered, kept sorted as candidates arrive. Separate so its parallel-list
 * bookkeeping (entity, key, hit point in step) can be tested directly.
 *
 * <ul>
 * <li>{@code Farthest} negates the key, so both orders are "ascending, drop the tail".</li>
 * <li>Linear insertion: bounded by the cap, which is small.</li>
 * </ul>
 */
public final class Ranked
{
    private final ObjectArrayList<Ref<EntityStore>> entities = new ObjectArrayList<>();
    private final DoubleArrayList keys = new DoubleArrayList();
    /** x,y,z triples parallel to {@link #entities}. */
    private final DoubleArrayList hits = new DoubleArrayList();

    /** 0 keeps all. */
    private final int cap;
    private final boolean farthest;

    public Ranked(int cap, boolean farthest)
    {
        this.cap = cap;
        this.farthest = farthest;
    }

    public int size() {
        return this.entities.size();
    }

    /**
     * @param distance squared distance from the sweep's origin (only the ordering is used)
     * @return whether it was kept
     */
    public boolean offer(Ref<EntityStore> entity, double distance, double hitX, double hitY, double hitZ)
    {
        double key = this.farthest ? -distance : distance;

        int at = 0;
        while (at < this.keys.size() && this.keys.getDouble(at) <= key) at++;

        // Full and sorts past everything held.
        if (this.cap > 0 && at >= this.cap && this.entities.size() >= this.cap) return false;

        this.keys.add(at, key);
        this.entities.add(at, entity);
        // Reverse order, so each insert pushes the previous one right and the triple lands x,y,z.
        this.hits.add(at * 3, hitZ);
        this.hits.add(at * 3, hitY);
        this.hits.add(at * 3, hitX);

        if (this.cap > 0 && this.entities.size() > this.cap) evictLast();
        return true;
    }

    private void evictLast()
    {
        int last = this.entities.size() - 1;
        this.entities.remove(last);
        this.keys.removeDouble(last);
        for (int i = 0; i < 3; i++) this.hits.removeDouble(this.hits.size() - 1);
    }

    public void drain(QueryResult out)
    {
        for (int i = 0; i < this.entities.size(); i++)
        {
            out.add(this.entities.get(i),
                this.hits.getDouble(i * 3), this.hits.getDouble(i * 3 + 1), this.hits.getDouble(i * 3 + 2));
        }
        this.entities.clear();
        this.keys.clear();
        this.hits.clear();
    }

    // ======================== INSPECTION ========================
    public Ref<EntityStore> entity(int index) {
        return this.entities.get(index);
    }

    public double hitX(int index) {
        return this.hits.getDouble(index * 3);
    }

    public double hitY(int index) {
        return this.hits.getDouble(index * 3 + 1);
    }

    public double hitZ(int index) {
        return this.hits.getDouble(index * 3 + 2);
    }
}
