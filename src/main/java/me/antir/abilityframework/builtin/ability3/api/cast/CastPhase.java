package me.antir.abilityframework.builtin.ability3.api.cast;

/**
 * WHEN a {@link CastHandler} runs. Declared as data on the handler rather than expressed by
 * which registry it was added to — the {@code ISystem} shape, not a bag of registries.
 */
public enum CastPhase
{
    /**
     * Before the verdict, alongside the funnel's own checks. A handler here may VETO the cast
     * ({@code event.fail(...)}), and nothing has committed yet — no cost, no cooldown, no lane.
     * The read-only probe paths run this too, so a veto is visible to the wheel and the AI.
     */
    PRECHECK,
    /**
     * After the gate passed and the cast is committing, before its timeline starts. Too late to
     * veto cleanly; this is where a host mod stamps state onto the cast it is about to run.
     */
    ACTIVATE,
    /**
     * The cast finished, however it finished — completed, interrupted, abandoned. The teardown seam.
     *
     * <p>Fires from BOTH terminal paths, which is the thing to know when writing a handler for it: a
     * one-shot ends inside the funnel on the tick it was pressed (its payload ran inline and it never
     * became a live cast), while a suspending cast ends from {@code CastOps.end}, possibly minutes
     * later and on nobody's press. Only the first has an {@code AbilityContext} — {@code context()}
     * is null on the second, because there is no cast in flight to have one.
     */
    END
}
