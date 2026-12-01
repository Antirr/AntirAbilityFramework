package me.antir.abilityframework.builtin.ability3.api.events.runner;

import com.hypixel.hytale.component.system.EcsEvent;
import me.antir.abilityframework.builtin.ability3.core.runner.RunnerOps;

/**
 * Cross-entity runner cascade (moves-runners-dispatch design 7): a runner ending on one
 * entity enqueues these for its dependents on OTHER entities; RunnerStopSystem applies
 * them at the sync point. Stale ids (the dependent already ended) fizzle on the id check.
 */
public class RunnerStopEvent extends EcsEvent
{
    private final int runnerId;
    /** {@link RunnerOps} END_* reason. */
    private final byte reason;

    public RunnerStopEvent(int runnerId, byte reason)
    {
        this.runnerId = runnerId;
        this.reason = reason;
    }

    public int runnerId() {
        return runnerId;
    }

    public byte reason() {
        return reason;
    }
}
