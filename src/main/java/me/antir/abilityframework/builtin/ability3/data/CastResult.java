package me.antir.abilityframework.builtin.ability3.data;

/** Validation funnel outcomes, ordered cheapest-first (design doc 7). */
public enum CastResult
{
    OK,
    UNKNOWN_ABILITY,
    NOT_LEARNED,
    PASSIVE,
    DISABLED,
    /** The targeted state/move exists but its one-shot unlock gate is still unmet. */
    LOCKED,
    BUSY,
    /**
     * The press was BUFFERED (moves-runners-dispatch design 5.3): a lane-matrix Queue
     * cell rejected it now but it fires when the blocking runner ends (within the
     * buffer window). Not an error — interactions stay quiet.
     */
    QUEUED,
    ON_COOLDOWN,
    NOT_CHARGED,
    CANT_AFFORD,
    CONDITION_FAILED,
    /**
     * A {@code Require} action aborted the payload mid-run — the cast self-determined a
     * failure. The move's {@code OnFail} handler runs and the charge bank is NOT spent.
     * Reported silently (no generic gate feedback), since OnFail owns the player messaging.
     */
    FAILED
}
