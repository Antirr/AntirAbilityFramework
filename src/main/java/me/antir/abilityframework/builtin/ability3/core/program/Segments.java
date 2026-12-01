package me.antir.abilityframework.builtin.ability3.core.program;

import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;

/**
 * Lowering and the segment WALK (cast-lifecycle-refactor step 4) — the pure half of the cast
 * machine, deliberately free of {@code Store}, {@code AbilityContext} and the logger so it is
 * unit-testable in a plain JUnit JVM (a full compile is not: {@code HytaleLogger}'s static init
 * needs the server's {@code LogManager}). {@code CastRuntime} supplies the effects.
 */
public final class Segments
{
    private Segments() {}

    /** Resolves a segment's duration to ticks for one live cast (level, cast speed, calculators). */
    public interface TickResolver
    {
        int ticksFor(Segment segment);
    }

    /** Where the walk stopped. Reused per call — never retained. */
    public static final class Step
    {
        /** Segment to arm, or -1 when the plan is finished. */
        public int armIndex = -1;
        /** Length of {@link #armIndex}, in ticks; 0 = endless (the held Duration-0 channel). */
        public int lengthTicks;
        /** The walk crossed the payload. The caller runs it BEFORE arming {@link #armIndex}. */
        public boolean ranPayload;
    }

    /**
     * Lowers a move's authored timeline keys into its segment plan. The keys stay exactly where
     * they were — this derives, it does not replace — so no JSON changed and
     * {@code Windup}/{@code Channel}/{@code Recovery} keep decoding as they always did.
     *
     * <p>A segment is emitted for every DECLARED key, not every non-zero one: a duration that
     * resolves to zero is skipped at runtime, per level and per calculator, which is a decision
     * the compiler cannot make.
     */
    public static Segment[] lower(AbilityProgram.Move move)
    {
        AbilityProgram.ChannelSpec channel = move.channel;
        move.charge = chargeOf(move);
        Segment[] plan = lower(move.charge, move.windupSeconds, move.onWindupStart, move.windupInterruptible,
            channel != null ? channel.durationSeconds : null,
            channel != null ? channel.intervalSeconds : null,
            channel != null ? channel.onStart : null,
            channel != null ? channel.onTick : null,
            channel != null ? channel.onEnd : null,
            channel != null && channel.interruptible,
            move.recoverySeconds);
        return plan;
    }

    /** The move's root {@code Chargeable}, lowered; null when the move declares no hold. */
    private static ChargeSpec chargeOf(AbilityProgram.Move move)
    {
        if (move.chargeMaxSeconds == null) return null;
        return new ChargeSpec(move.chargeMinSeconds, move.chargeMaxSeconds, move.chargeThresholds,
            move.chargeStepNames, move.chargeReadout, move.chargeOnTier, move.chargeCastAtFull,
            move.chargeBoostVarKey, move.chargeBoostPerUnit);
    }

    /**
     * {@link #lower(AbilityProgram.Move)} on loose fields. The parameter list is long on purpose:
     * touching {@code AbilityProgram} at all drags in its logger, whose static init a plain JUnit
     * JVM cannot complete, and this is the function worth being able to test directly.
     *
     * <p>A null duration means the key was not declared and the segment is not emitted.
     */
    public static Segment[] lower(ScaledFloat windupSeconds, ActionList onWindupStart, boolean windupInterruptible,
                                  ScaledFloat channelDuration, ScaledFloat channelInterval,
                                  ActionList channelOnStart, ActionList channelOnTick, ActionList channelOnEnd,
                                  boolean channelInterruptible, ScaledFloat recoverySeconds)
    {
        return lower(null, windupSeconds, onWindupStart, windupInterruptible, channelDuration, channelInterval,
            channelOnStart, channelOnTick, channelOnEnd, channelInterruptible, recoverySeconds);
    }

    public static Segment[] lower(ChargeSpec charge,
                                  ScaledFloat windupSeconds, ActionList onWindupStart, boolean windupInterruptible,
                                  ScaledFloat channelDuration, ScaledFloat channelInterval,
                                  ActionList channelOnStart, ActionList channelOnTick, ActionList channelOnEnd,
                                  boolean channelInterruptible, ScaledFloat recoverySeconds)
    {
        int count = 1; // the payload, always
        if (charge != null) count++;
        if (windupSeconds != null) count++;
        if (channelDuration != null) count++;
        if (recoverySeconds != null) count++;

        Segment[] segments = new Segment[count];
        int at = 0;
        if (charge != null)
        {
            // Zero length + endlessWhenHeld is the same rule the Duration-0 channel uses, and it is
            // why nothing else had to learn about charging: a hold is endless until released, and
            // for any door that is NOT a held press the segment simply is not there. So an NPC or a
            // trigger casting the same move walks straight past it, exactly as it always did.
            Segment segment = new Segment(Segment.KIND_CHARGE, ScaledFloat.of(0.0f), ScaledFloat.of(0.0f),
                null, null, null, null, true, false, true);
            segment.charge = charge;
            segments[at++] = segment;
        }
        if (windupSeconds != null)
            segments[at++] = new Segment(Segment.KIND_WINDUP, windupSeconds, null,
                onWindupStart, null, null, windupInterruptible, false, false);
        if (channelDuration != null)
            segments[at++] = new Segment(Segment.KIND_CHANNEL, channelDuration, channelInterval,
                channelOnStart, channelOnTick, channelOnEnd, channelInterruptible, false, true);
        segments[at++] = new Segment(Segment.KIND_PAYLOAD, null, null, null, null, null, false, false, false);
        if (recoverySeconds != null)
            segments[at] = new Segment(Segment.KIND_RECOVERY, recoverySeconds, null,
                null, null, null, false, true, false);
        return segments;
    }

    /**
     * Walks the plan from {@code from} to the next segment that actually SUSPENDS, reporting
     * whether the payload was crossed on the way. This is the whole state machine: zero-length
     * segments are skipped, the payload is passed through (it never suspends), and the first
     * segment with a length is where the cast waits.
     *
     * <p>Contract: when {@link Step#ranPayload} is set the caller runs the payload FIRST, then
     * arms {@link Step#armIndex}. The lowering only ever places the payload before the recovery,
     * so "crossed it, then armed" is always the right order.
     *
     * <p>{@code held} distinguishes the two readings of a zero-length channel: skipped normally,
     * endless for a held press.
     */
    public static void walk(Segment[] segments, int from, boolean held, TickResolver resolver, Step out)
    {
        out.armIndex = -1;
        out.lengthTicks = 0;
        out.ranPayload = false;
        for (int i = Math.max(0, from); i < segments.length; i++)
        {
            Segment segment = segments[i];
            if (segment.kind == Segment.KIND_PAYLOAD)
            {
                out.ranPayload = true;
                continue;
            }
            int ticks = resolver.ticksFor(segment);
            if (ticks <= 0)
            {
                // A zero-length channel on a HELD press is the Duration-0 shape: endless, not absent.
                if (!segment.endlessWhenHeld || !held) continue;
                ticks = 0;
            }
            out.armIndex = i;
            out.lengthTicks = ticks;
            return;
        }
    }

    /** The plan's payload index (always present in a lowered plan; -1 defensively). */
    public static int payloadIndex(Segment[] segments)
    {
        for (int i = 0; i < segments.length; i++)
            if (segments[i].kind == Segment.KIND_PAYLOAD) return i;
        return -1;
    }
}
