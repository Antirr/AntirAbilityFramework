package me.antir.abilityframework.builtin.ability3.component.resource;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Resource;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import org.joml.Vector3d;

import java.util.ArrayList;

/**
 * Per-world, per-tick roster of clash-capable projectiles for {@code ProjectileClashSystem}'s
 * pair detection. Ability constructs are usually absent from the engine's tangible KD-tree
 * (model-less ones carry no BoundingBox), so a spatial scan cannot find them — instead each
 * scanning projectile appends itself here as it ticks, and pairs off against the entries earlier
 * projectiles left this same tick. Cleared lazily on the first touch of a new tick; entries are
 * pooled so steady state allocates nothing.
 */
public class ClashLedger implements Resource<EntityStore>
{
    /** One scanning projectile's position + reach this tick. */
    public static final class Entry
    {
        public Ref<EntityStore> ref;
        public double x;
        public double y;
        public double z;
        public float radius;
    }

    private final ArrayList<Entry> entries = new ArrayList<>();
    private final ArrayList<Entry> pool = new ArrayList<>();
    private long tick = Long.MIN_VALUE;

    public static ResourceType<EntityStore, ClashLedger> getResourceType() {
        return AbilitiesModule.clashLedgerType();
    }

    /** Drops the previous tick's roster on the first touch of a new tick. */
    public void beginTick(long worldTick)
    {
        if (tick == worldTick) return;
        tick = worldTick;
        pool.addAll(entries);
        entries.clear();
    }

    public void add(Ref<EntityStore> ref, Vector3d pos, float radius)
    {
        Entry entry = pool.isEmpty() ? new Entry() : pool.remove(pool.size() - 1);
        entry.ref = ref;
        entry.x = pos.x;
        entry.y = pos.y;
        entry.z = pos.z;
        entry.radius = radius;
        entries.add(entry);
    }

    public int size() {
        return entries.size();
    }

    public Entry get(int index) {
        return entries.get(index);
    }

    @Override
    public Resource<EntityStore> clone()
    {
        // Per-tick transient roster: a copy starts empty, like ConstructActionStage.
        return new ClashLedger();
    }
}
