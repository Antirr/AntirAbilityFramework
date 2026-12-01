package me.antir.abilityframework.builtin.attributes.bench;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Resource;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.attributes.AttributesModule;

import java.util.ArrayList;
import java.util.function.Consumer;

/**
 * Per-world state machine for one {@code /attribute bench real} run: spawn entities → settle a
 * few ticks (so spawn + component-add cost is excluded) → sample the sweep system's engine metric
 * over a window → report → despawn. World-thread only. One run at a time per world.
 */
public class AttributeBenchState implements Resource<EntityStore>
{
    public enum Phase { IDLE, SETTLE, SAMPLE, CLEANUP }

    private Phase phase = Phase.IDLE;
    private int settleRemaining;
    private int sampleRemaining;
    private int entityCount;
    private int attrCount;
    private final ArrayList<Ref<EntityStore>> spawned = new ArrayList<>();
    private Consumer<String> out = s -> {};

    public static ResourceType<EntityStore, AttributeBenchState> getResourceType() {
        return AttributesModule.get().getAttributeBenchStateType();
    }

    public boolean isIdle() {
        return phase == Phase.IDLE;
    }

    public Phase getPhase() {
        return phase;
    }

    /** Begins the settle phase after entities have already been spawned + tracked. */
    public void begin(int settleTicks, int sampleTicks, int entityCount, int attrCount, Consumer<String> out)
    {
        this.phase           = Phase.SETTLE;
        this.settleRemaining = Math.max(1, settleTicks);
        this.sampleRemaining = Math.max(1, sampleTicks);
        this.entityCount     = entityCount;
        this.attrCount       = attrCount;
        this.out             = out != null ? out : s -> {};
    }

    /** @return true when the settle window just elapsed (caller moves to SAMPLE). */
    public boolean tickSettle()
    {
        return --settleRemaining <= 0;
    }

    /** @return true when the sample window just elapsed (caller reads the metric + reports). */
    public boolean tickSample()
    {
        return --sampleRemaining <= 0;
    }

    public void toSample() {
        phase = Phase.SAMPLE;
    }

    public void toCleanup() {
        phase = Phase.CLEANUP;
    }

    public void toIdle() {
        phase = Phase.IDLE;
    }

    public int getEntityCount() {
        return entityCount;
    }

    public int getAttrCount()   {
        return attrCount;
    }

    public Consumer<String> out() {
        return out;
    }

    public void track(Ref<EntityStore> ref) {
        spawned.add(ref);
    }

    public int aliveCount()
    {
        int alive = 0;
        for (Ref<EntityStore> ref : spawned) if (ref.isValid()) alive++;
        return alive;
    }

    /** Despawns every tracked entity still alive and resets to idle. Returns the count removed. */
    public int clear(ComponentAccessor<EntityStore> accessor)
    {
        int removed = 0;
        for (Ref<EntityStore> ref : spawned)
        {
            if (ref.isValid())
            {
                accessor.removeEntity(ref, EntityStore.REGISTRY.newHolder(), RemoveReason.REMOVE);
                removed++;
            }
        }
        spawned.clear();
        phase = Phase.IDLE;
        return removed;
    }

    @Override
    public Resource<EntityStore> clone()
    {
        var copy = new AttributeBenchState();
        return copy;
    }
}
