package me.antir.abilityframework.builtin.ability.data.constructEntity;

import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.builtin.ability.data.values.Value;

import javax.annotation.Nullable;

/**
 * One beat a construct keeps, at a rate of its own.
 *
 * <pre>
 * "Pulses": {
 *   "Well":   { "Interval": 0.5, "Do": [ … knock and hurt … ] },
 *   "Bite":   { "Interval": 0.1, "Do": [ … sweep and carve … ] },
 *   "Impact": { "Interval": 0.1, "State": [ "Launched" ], "Do": [ … ] }
 * }
 * </pre>
 *
 * <ul>
 * <li>Rows exist so behaviours with different rates (a slow nudge, a fast carve) tune independently.</li>
 * <li>{@code State}: list of states the row runs in; absent means every state.</li>
 * <li>{@code SureHit}: marks the row as guaranteed offence (see {@link #sureHit}).</li>
 * <li>Each row keeps its own absolute deadline (no nesting under a faster beat, which would round rates
 *     to its multiples). Rows due on the same tick share one context.</li>
 * </ul>
 */
public final class ConstructPulse
{
    public static final ConstructPulse[] EMPTY_ARRAY = new ConstructPulse[0];

    /** Diagnostics only; a row is addressed by its index. */
    private final String id;

    /** Seconds between beats, resolved once at spawn against the stamped params. */
    private final Value interval;

    private final ActionList actions;

    /** Bitmask over state indices, or 0 for every state. */
    private final long states;

    /**
     * Marks a guaranteed-offence row. The framework ignores it; mods ask which rows are guaranteed
     * (e.g. ArcaneContent's sure-hit binding vow), as opposed to upkeep or other named rows.
     */
    private final boolean sureHit;

    /** For a marked row: whether it starts on for a caster who has never chosen. Ignored by the framework. */
    private final boolean sureHitDefault;

    public ConstructPulse(String id, Value interval, ActionList actions, long states, boolean sureHit,
                          boolean sureHitDefault)
    {
        this.id = id;
        this.interval = interval;
        this.actions = actions != null ? actions : ActionList.EMPTY;
        this.states = states;
        this.sureHit = sureHit;
        this.sureHitDefault = sureHitDefault;
    }

    public String id() {
        return this.id;
    }

    public boolean sureHit() {
        return this.sureHit;
    }

    public boolean sureHitDefault() {
        return this.sureHitDefault;
    }

    @Nullable
    public Value interval() {
        return this.interval;
    }

    public ActionList actions() {
        return this.actions;
    }

    public boolean runsIn(int state)
    {
        if (this.states == 0L) return true;
        return state >= 0 && state < 64 && (this.states & 1L << state) != 0L;
    }

    @Override
    public String toString() {
        return "ConstructPulse{" + this.id + "}";
    }
}
