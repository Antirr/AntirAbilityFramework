package me.antir.abilityframework.builtin.ability3.data;

/**
 * WHY a cast stopped — the diagnostic axis {@link CastResult} does not carry.
 *
 * <p>{@code CastResult} answers "what did the funnel decide" (OK / ON_COOLDOWN / FAILED / ...);
 * a bare {@code FAILED} tells a HUD nothing it can render and tells a listening plugin
 * nothing it can react to. This enum answers "which check said no", and pairs with the
 * free-form detail string on {@link AbilityContext#failDetail} plus the optional
 * {@code Throwable} carried by {@code AbilityFizzleEvent}.
 *
 * <p>Every value is reported through {@code AbilityFizzleEvent}, so feedback surfaces
 * subscribe once instead of pattern-matching on messages.
 */
public enum FailReason
{
    /** Nothing failed — the resting value on a healthy context. */
    NONE,

    // ---- gate/funnel rejections (set by AbilityActivator from a CastResult) ----
    /** No compiled program for the requested id. */
    UNKNOWN_ABILITY,
    /** The caster has not learned the ability and the door is not forced. */
    NOT_LEARNED,
    /** The ability is passive and cannot be pressed. */
    PASSIVE,
    /** The book slot's castable bit is clear (policy suppression). */
    DISABLED,
    /** The targeted state/move exists but its one-shot unlock gate is unmet. */
    LOCKED,
    /** A lane/band conflict hard-rejected the press. */
    LANE_BUSY,
    /** No charge available, or the between-charges gate is still closed. */
    COOLDOWN,
    /** A minimum-charge press was released too early. */
    UNDERCHARGED,

    // ---- in-payload failures (set by actions through AbilityContext#fail) ----
    /** A {@code Cost} action could not afford its price. */
    COST,
    /** A {@code Charges} action found no charge to spend. */
    CHARGES,
    /** A guard action (Stat, Value, Airborne, Sneaking, Chance, Level, HasEffect, ...) evaluated false. */
    GUARD,
    /** A {@code Query}/target guard matched fewer entities than its {@code AtLeast}. */
    NO_TARGETS,
    /** A {@code HasFlag} test did not match the required presence. */
    FLAG,
    /** A {@code FetchValue}/data read found nothing to read. */
    MISSING_VALUE,
    /** A captured {@code Ref} was consumed or is no longer valid. */
    MISSING_REF,
    /** {@code OncePerCast} already ran for this cast id. */
    ALREADY_RUN,
    /** An authored {@code Fail} action — the content deliberately aborted. */
    EXPLICIT,

    /**
     * An action threw. The payload is aborted rather than letting the exception escape into
     * the world tick; the {@code Throwable} rides along on the fizzle event. This is the
     * value that turns a crashed world thread into one logged, attributable bad cast.
     */
    ACTION_ERROR,

    /** A failure recorded before this enum existed, or by third-party code that did not classify it. */
    UNSPECIFIED
}
