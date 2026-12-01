package me.antir.abilityframework.builtin.ability3.component.runtime;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.core.runner.Lanes;
import me.antir.abilityframework.builtin.ability3.core.runner.Runner;

/**
 * The live runners on one entity (moves-runners-dispatch design 4.1): a small inline
 * array, present ONLY while something is suspended — archetype membership IS the "is
 * anything happening?" filter, so idle entities cost zero bytes and zero cycles.
 * Removed when the last runner ends (see RunnerTickSystem/RunnerOps). Deliberately
 * non-persistent: relog clears combat state (design 13.5).
 *
 * <p>Typical population is 1–4; every query below is a plain scan, no masks to keep
 * coherent. Ids are monotonic and never reused, so a stale handle self-heals on one
 * int compare.
 */
public class Runners implements Component<EntityStore>
{
    private static final Runner[] EMPTY = new Runner[0];

    private Runner[] runners = EMPTY;
    private int count;
    private int nextId = 1;

    public static ComponentType<EntityStore, Runners> getComponentType() {
        return AbilitiesModule.runnersType();
    }

    public int count() {
        return count;
    }

    public Runner at(int index) {
        return runners[index];
    }

    /** Adds a runner, stamping its owner-scoped id. */
    public void add(Runner runner)
    {
        if (count == runners.length) runners = java.util.Arrays.copyOf(runners, Math.max(2, count * 2));
        runner.id = nextId++;
        runners[count++] = runner;
    }

    /** The live runner with this id, or null (stale handles fizzle here). */
    public Runner byId(int id)
    {
        for (int i = 0; i < count; i++)
            if (runners[i].id == id) return runners[i];
        return null;
    }

    /**
     * The runner occupying a lane, or null. One runner per lane per entity (design
     * 5.1.2). Ending runners are semantically gone and never returned.
     */
    public Runner inLane(int lane)
    {
        if (lane == Lanes.NONE) return null;
        for (int i = 0; i < count; i++)
            if (runners[i].lane == lane && !runners[i].isEnding()) return runners[i];
        return null;
    }

    /** Whether the lane is occupied — the legacy BUSY check is {@code laneOccupied(Lanes.CAST)}. */
    public boolean laneOccupied(int lane) {
        return inLane(lane) != null;
    }

    /**
     * Whether a live channel runner is sustaining — the "is this entity guarding/channeling?"
     * query external systems ask (STO guard). Since the cast extraction the timeline half of
     * this question belongs to {@code CastState.isChanneling}; callers that mean "either" ask
     * both, which is what {@code CastQueries} is for.
     */
    public boolean isChanneling()
    {
        for (int i = 0; i < count; i++)
        {
            Runner runner = runners[i];
            if (!runner.isEnding() && runner.kind == Runner.KIND_CHANNEL) return true;
        }
        return false;
    }

    /** Swap-removes the runner (order is not semantic). @return false when not present. */
    public boolean remove(Runner runner)
    {
        for (int i = 0; i < count; i++)
        {
            if (runners[i] == runner)
            {
                runners[i] = runners[--count];
                runners[count] = null;
                return true;
            }
        }
        return false;
    }

    public boolean isEmpty() {
        return count == 0;
    }

    @Override
    public Component<EntityStore> clone()
    {
        Runners copy = new Runners();
        copy.nextId = nextId;
        copy.count = count;
        copy.runners = count == 0 ? EMPTY : new Runner[count];
        for (int i = 0; i < count; i++)
            copy.runners[i] = runners[i].copy();
        return copy;
    }
}
