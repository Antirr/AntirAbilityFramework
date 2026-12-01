package me.antir.abilityframework.builtin.ability3.core.cast;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.core.program.Segment;

/**
 * What a segment KIND does beyond the four generic rules — the seam that took the
 * {@code isCharge()} branches out of {@link CastRuntime}.
 *
 * <p>{@code CastRuntime}'s own doc has always claimed the machine is four rules (arm, end,
 * complete, pulse), but charging had grown a case in four of its five methods: a clock to start on
 * arm, a body that replaced the channel pulse, a minimum to test on complete, and a readout to
 * close on both terminal paths. Every future kind — a chant, a stance ramp, a cancel window —
 * would have cost four more. Here a kind costs ONE object, registered against its
 * {@link Segment#kind} in {@link SegmentBehaviors}.
 *
 * <p>Deliberately in {@code core.cast} and looked up by kind rather than held on {@link Segment}:
 * a behavior needs {@code Store} and the runtime, and {@code core.program} — which lowers the plan
 * and is unit-tested in a plain JUnit JVM — must not gain a dependency on either.
 *
 * <p>All hooks are no-ops by default, so {@link #NONE} is the whole of a windup, a payload and a
 * recovery: they were never more than "wait, then advance".
 */
public interface SegmentBehavior
{
    /** {@link #onComplete} verdict: run the segment's lists and advance to the next segment. */
    byte ADVANCE = 0;
    /**
     * {@link #onComplete} verdict: the segment's own terms were not met, so the CAST fails here —
     * the move's {@code OnFail} runs and nothing advances. A charge released under its authored
     * minimum is the case this exists for.
     */
    byte ABORT = 1;

    /** The default: a segment that only waits. */
    SegmentBehavior NONE = new SegmentBehavior() {};

    /**
     * The segment was armed — its schedule is already written, so this is where a kind starts
     * whatever clock or scratch it needs.
     */
    default void onArm(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                       Ref<EntityStore> owner, Cast cast, Segment segment, long tick) {}

    /**
     * One pulse.
     *
     * @return whether the GENERIC channel pulse should still run afterwards. A kind that owns its
     * pulse entirely (charging) returns false.
     */
    default boolean onPulse(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                            Ref<EntityStore> owner, Cast cast, Segment segment, long tick) {
        return true;
    }

    /**
     * The segment is ending NORMALLY, before its {@code OnEnd}/{@code OnComplete} lists run and
     * before the walk advances — the last point at which a kind can refuse.
     *
     * @return {@link #ADVANCE} or {@link #ABORT}
     */
    default byte onComplete(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                            Ref<EntityStore> owner, Cast cast, Segment segment, long tick) {
        return ADVANCE;
    }

    /**
     * The segment ended, on EITHER path — for tearing down anything {@link #onArm} raised that
     * must not outlive it (a live readout, a reservation).
     *
     * @param completed false when this was an interrupt
     */
    default void onEnd(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                       Ref<EntityStore> owner, Cast cast, Segment segment, boolean completed) {}

    /**
     * Whether this kind is watched every tick regardless of its authored interval. A hold is: its
     * interval lowers to 0 and the tier crossings, the auto-fire and the readout all need the
     * finest cadence available.
     */
    default boolean pulsesEveryTick() {
        return false;
    }
}
