package me.antir.abilityframework.builtin.ability3.core.program;

import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;

/**
 * One stretch of a cast's timeline (cast-lifecycle-refactor step 4). A move compiles to an
 * ordered {@code Segment[]} and a live cast is "segment i until tick T" — which is what
 * replaced {@code TimelineDriver}'s three-case switch over an untyped {@code driverState}.
 *
 * <p>The four kinds differ in two fields, not in behaviour (the refactor's phases-collapse
 * table): a body, and what ends them. Everything else — arm, pulse, end, advance — is one
 * loop in {@code CastRuntime}, so a new kind costs a lowering rule rather than a case.
 *
 * <p>{@link #kind} survives as a QUERY axis, not a dispatch one: "is this entity channeling"
 * (the guard systems, the channel variant provider) and "winding up" (the NPC advisor) are
 * real external questions and the segment is the only thing that can answer them.
 */
public final class Segment
{
    /**
     * The pre-commit HOLD. Exists only for a held press (like a Duration-0 channel), ticks every
     * tick to advance tiers and feed readouts, and ends on release or on reaching full.
     */
    public static final byte KIND_CHARGE = 4;
    /** Timed lead-in; empty body. Ends on duration, then the next segment. */
    public static final byte KIND_WINDUP = 0;
    /** Ticking body; ends on duration, release, or an aborting pulse. Runs {@link #onEnd} either way. */
    public static final byte KIND_CHANNEL = 1;
    /** The payload. Instant, never suspends, never occupies a lane by itself. */
    public static final byte KIND_PAYLOAD = 2;
    /** Timed tail-out; empty body, uninterruptible, compressed by cast speed. */
    public static final byte KIND_RECOVERY = 3;

    public static final Segment[] EMPTY_ARRAY = new Segment[0];

    public final byte kind;
    /** Nullable = instant (the payload); resolves to <= 0 = skipped, unless {@link #endlessWhenHeld}. */
    public final ScaledFloat duration;
    /** Nullable = never pulses. */
    public final ScaledFloat interval;
    /** Runs when this segment is ARMED (the wind-up's OnWindupStart, the channel's OnStart). */
    public final ActionList onStart;
    public final ActionList onTick;
    /** Runs when the segment ends for ANY reason — completed or interrupted. */
    public final ActionList onEnd;
    /** Runs only on a NORMAL end (duration elapsed / released), AFTER {@link #onEnd}. */
    public final ActionList onComplete;
    public final boolean interruptible;
    /** Divide the resolved duration by the caster's cast-speed factor (recovery only, today). */
    public final boolean castSpeedScaled;
    /**
     * A zero-length CHANNEL is normally skipped; with this set and the cast HELD it is instead
     * ENDLESS — the {@code Duration: 0} held-input shape, which is why the two cannot share the
     * plain zero-length rule.
     */
    public final boolean endlessWhenHeld;
    /** Set on a {@link #KIND_CHARGE} segment only; null everywhere else. */
    public ChargeSpec charge;

    public Segment(byte kind, ScaledFloat duration, ScaledFloat interval, ActionList onStart, ActionList onTick,
                   ActionList onEnd, boolean interruptible, boolean castSpeedScaled, boolean endlessWhenHeld)
    {
        this(kind, duration, interval, onStart, onTick, onEnd, null, interruptible, castSpeedScaled, endlessWhenHeld);
    }

    public boolean isCharge() {
        return kind == KIND_CHARGE;
    }

    public Segment(byte kind, ScaledFloat duration, ScaledFloat interval, ActionList onStart, ActionList onTick,
                   ActionList onEnd, ActionList onComplete, boolean interruptible, boolean castSpeedScaled,
                   boolean endlessWhenHeld)
    {
        this.kind = kind;
        this.duration = duration;
        this.interval = interval;
        this.onStart = onStart != null ? onStart : ActionList.EMPTY;
        this.onTick = onTick != null ? onTick : ActionList.EMPTY;
        this.onEnd = onEnd != null ? onEnd : ActionList.EMPTY;
        this.onComplete = onComplete != null ? onComplete : ActionList.EMPTY;
        this.interruptible = interruptible;
        this.castSpeedScaled = castSpeedScaled;
        this.endlessWhenHeld = endlessWhenHeld;
    }

    public boolean isChannel() {
        return kind == KIND_CHANNEL;
    }

    /** Debug/inspect label — the string the old {@code ST_*} switch produced. */
    public String label()
    {
        return switch (kind)
        {
            case KIND_CHARGE -> "Charge";
            case KIND_WINDUP -> "Windup";
            case KIND_CHANNEL -> "Channel";
            case KIND_PAYLOAD -> "Payload";
            case KIND_RECOVERY -> "Recovery";
            default -> "?" + kind;
        };
    }
}
