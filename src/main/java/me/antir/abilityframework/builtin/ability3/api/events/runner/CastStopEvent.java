package me.antir.abilityframework.builtin.ability3.api.events.runner;

import com.hypixel.hytale.component.system.EcsEvent;

/**
 * Ends one live cast at the sync point — the {@code CastState} twin of {@link RunnerStopEvent},
 * for callers that hold an id but no {@code CommandBuffer} (the clash resolver, the debug
 * command). Stale ids fizzle on the id check.
 *
 * <p>Separate from {@link RunnerStopEvent} rather than carrying a container discriminator: the
 * two id spaces are independent, so one event that could mean either would have to be told which,
 * every time, by every caller.
 */
public class CastStopEvent extends EcsEvent
{
    private final int castEntryId;
    /** {@code RunnerOps} END_* reason (shared vocabulary — a cascade crosses containers). */
    private final byte reason;

    public CastStopEvent(int castEntryId, byte reason)
    {
        this.castEntryId = castEntryId;
        this.reason = reason;
    }

    public int castEntryId() {
        return castEntryId;
    }

    public byte reason() {
        return reason;
    }
}
