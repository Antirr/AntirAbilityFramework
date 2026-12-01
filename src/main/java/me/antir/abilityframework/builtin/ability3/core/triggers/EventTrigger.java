package me.antir.abilityframework.builtin.ability3.core.triggers;

import com.hypixel.hytale.logger.HytaleLogger;

/**
 * The EVENT-DOOR kind of {@link Trigger}: watches one {@link TriggerFamily} — its bit and
 * its payload in a single declaration — and is matched against that family's PAYLOAD by the
 * shared dispatch when it fires. This is the ONLY kind stored in the compiled event-trigger
 * arrays ({@code AbilityProgram.eventTriggers} / {@code Move.eventTriggers}); bindings fold
 * away at compile and tick triggers live in their own arrays.
 *
 * <p><b>The payload seam.</b> A door names its family once, in {@link #family()}, and gets
 * both halves from it: {@link #typeBit()} is derived, and {@link #matches(int, Object)}
 * receives the payload already typed and non-null. There is no per-family field on a shared
 * event object and no cast or null-guard to write. The payload is whatever the firing system
 * chose to hand over: an engine type verbatim ({@code Damage}), a framework type
 * ({@code AbilityProgram}), or a record the trigger declares next to itself
 * ({@link OnVolumeTrigger.Volume}). Doors whose bit is the whole event
 * ({@link OnDeathTrigger}, {@link OnSelectTrigger}) are {@code EventTrigger<Void>} and never
 * override {@code matches}.
 *
 * <p>Because the family carries both facts, a door's bit and its payload type cannot drift
 * apart, and {@code fireTrigger} type-checks the pairing at the call site. What the compiler
 * still can't see is two families sharing a payload type — so a mismatch that slips through
 * leaves the door shut and says so once ({@link #matchesPayload}) rather than opening on a
 * payload it cannot read.
 *
 * <p>Downstream projects extend triggers by subclassing THIS — see the recipe on
 * {@link Trigger}.
 *
 * @param <P> the payload this door's event family carries; {@link Void} for payload-less doors
 */
public abstract class EventTrigger<P> extends Trigger
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    /** One warning per authored door: a mis-paired family would otherwise log every firing. */
    private boolean warnedMismatch;

    /**
     * The family this door watches — its bit AND the payload it reads, in one declaration
     * (see {@link TriggerFamily}). Erasure leaves the base no way to recover {@code P} on
     * its own, and this is the token that turns a wrong bit/payload pairing into a reported
     * error instead of a ClassCastException.
     */
    public abstract TriggerFamily<P> family();

    /** Derived from {@link #family()} — a door's bit and its payload can never disagree. */
    @Override
    public final int typeBit() {
        return family().bit();
    }

    /**
     * Per-event filter, run once the shared dispatch has matched this trigger's bit AND its
     * variant gate. {@code payload} is this family's payload, already typed and non-null
     * (null only for a {@code Void} door, which has no payload and normally does not
     * override this). The default accepts every event — override only to add a
     * threshold/tag gate. Must stay a PURE filter: the dispatch may evaluate it even after
     * a sibling already matched.
     */
    public boolean matches(int level, P payload) {
        return true;
    }

    /**
     * The dispatch's entry: checks the payload against the family's declared type and hands
     * it to {@link #matches} typed. A payload of another family cannot reach a door's own
     * filter, so no override ever needs a cast or an instanceof.
     *
     * <p>Still needed with typed firing: {@link TriggerFamily} makes the FIRE side safe, but
     * families sharing a payload type (the four damage ones) are interchangeable to the
     * compiler, and a stateful source dispatches by bit alone.
     */
    public final boolean matchesPayload(int level, Object payload)
    {
        Class<P> type = family().payloadType();
        if (type == Void.class)
            return payload == null ? matches(level, null) : reportMismatch(payload);
        if (type.isInstance(payload)) return matches(level, type.cast(payload));
        return reportMismatch(payload);
    }

    /** A wrong bit/payload pairing: never silent (the door would just look dead), never fatal. */
    private boolean reportMismatch(Object payload)
    {
        if (!warnedMismatch)
        {
            warnedMismatch = true;
            LOGGER.atWarning().log("trigger %s watches family %s (payload %s) but that bit fired with %s — the door "
                    + "stays shut; the firing system is pairing the wrong family with the wrong payload",
                getClass().getSimpleName(), family().name(), family().payloadType().getSimpleName(),
                payload == null ? "no payload" : payload.getClass().getName());
        }
        return false;
    }
}
