package me.antir.abilityframework.builtin.ability3.core.cast;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.program.Segment;
import me.antir.abilityframework.builtin.ability3.core.runner.Lanes;

/**
 * One cast in flight (cast-lifecycle-refactor step 4) — the caster-side, lane-taking half of
 * what {@code Runner} used to be. Pooled, and holding the same folded capture record, so a
 * suspension still costs ONE acquire.
 *
 * <p>What is NOT here is the point: no {@code driver}, no {@code kind}, no {@code driverState}.
 * A cast is "segment {@link #segmentIndex} of this move until {@link #endTick}"; behaviour comes
 * from the compiled {@link Segment} plan rather than from a polymorphic wake dispatch, and the
 * container it lives in ({@code CastState} vs {@code Runners}) is the discriminator that
 * {@code kind} + {@code FLAG_FOREIGN} used to be.
 *
 * <p>Capture rules are unchanged (design 4.3): caster/source/charge cross the suspension, RNG
 * re-derives from (castId, wake tick), expression temporaries do not cross. The identity block
 * below is a pickled {@code AbilityContext}, which is what lets {@link CastOps#beginWakeContext}
 * rebuild one on every wake.
 */
public final class Cast implements DependencyAnchor
{
    /** {@code flags} bit: damage while live interrupts this cast. */
    public static final byte FLAG_INTERRUPTIBLE = 1;
    /** {@code flags} bit: set while the cast is being torn down — re-entrant ends are no-ops. */
    public static final byte FLAG_ENDING = 2;
    /** {@code flags} bit: held-input cast — a Duration-0 channel segment runs until release. */
    public static final byte FLAG_HELD = 4;
    /**
     * {@code flags} bit: end as ABANDON (no segment callbacks) when {@link #endTick} fires — set
     * by EndCast(Complete:false) from inside the cast's own wake, where an immediate teardown
     * would release the object mid-execution.
     */
    public static final byte FLAG_ABANDON = 8;
    /**
     * {@code flags} bit: rebuilt from a saved record on load rather than raised by a press. Set
     * for the cast's whole life and surfaced to every wake as {@code AbilityContext.restored}
     * (the {@code Restored} guard), so a body can tell the stance predates this session.
     */
    public static final byte FLAG_RESTORED = 16;

    /** Owner-scoped id, monotonic, never reused — a stale handle self-heals on one int compare. */
    public int id;
    public int lane = Lanes.NONE;
    public int band = Lanes.BAND_DEFAULT;
    public byte flags;

    /** Which {@link Segment} of {@link #plan()} is running. */
    public int segmentIndex;
    /**
     * An OWN plan, overriding the move's. This is what makes a side-channel structurally a cast:
     * a {@code Channel} or {@code Windup} action carries a one-segment plan of its own instead of
     * a move timeline, and everything downstream — arm, pulse, end, advance, interrupt — is the
     * same walk. Null = use the move's.
     */
    public Segment[] plan;
    /** The action that installed an own-plan cast, notified when it ends; null for a move timeline. */
    public CastSource source;

    // ---- persistence (the Persistent flag on a side-channel) ----
    /**
     * Whether this cast survives a relog. Non-persistent is the DEFAULT and stays that way for
     * every move timeline — a wind-up must not come back after a logout (design 13.5).
     */
    public boolean persistent;
    /**
     * Restore address, second half: which channel on {@link #lane} within the program this is.
     * Almost always 0; a program installing two channels on one lane is what it is for. The lane
     * is saved by NAME because ids intern in first-seen order and are not stable across restarts.
     */
    public int restoreOrdinal;
    /**
     * Ticks left when this stance was last snapshotted; 0 = endless. Refreshed on each pulse and
     * again when the owner unloads, so a finite channel comes back with what it had left and
     * offline time never counts against it.
     */
    public int savedRemainingTicks;

    // ---- capture record (pooled; a pickled AbilityContext) ----
    /** Attribution: who cast this. */
    public Ref<EntityStore> caster;
    /** Spatial anchor at capture (a construct for construct-driven lists); falls back to owner. */
    public Ref<EntityStore> self;
    public AbilityProgram program;
    /** Encoded move reference within {@link #program} (see {@code AbilityProgram.encodeMoveRef}). */
    public int moveIndex;
    /** Caster's book slot; -1 for slotless (forced/unlearned) casts. */
    public int slot = -1;
    public int level = 1;
    public long castId;
    public float chargeFraction = 1.0f;
    /** Completed stepped-charge steps at capture (0 = none); crosses the suspension like the fraction. */
    public int chargeLevel;
    public boolean fromTrigger;
    /** Target seeded by the activating door (e.g. the attacker); session-local. */
    public Ref<EntityStore> seededTarget;
    /** Input-slot ordinal the cast was pressed from; combo hints re-target it on wake. */
    public int pressOrdinal = -1;

    // ---- charge (a live KIND_CHARGE segment) ----
    /** Tick the hold began; the charge clock's origin. */
    public long chargeStartTick;
    /** Authored tiers whose OnTier has already fired this hold — each crosses exactly once. */
    public int tiersFired;
    /**
     * Cooldown DEFERRED past the hold. A charge press must not spend the ability's cooldown just
     * for being held: a tap that ends up selecting rather than casting, or a hold released under
     * its minimum, has to leave the slot untouched. So a move with a charge segment arms its
     * cooldown when that segment COMPLETES — the moment the old code called castMove — and every
     * other move still arms it at activation. -1 = nothing deferred.
     */
    public int pendingCooldownTicks = -1;
    public long pendingBetweenTicks;

    // ---- schedule ----
    public long startTick;
    /** Absolute end of the current segment; {@link Long#MAX_VALUE} = until released/stopped. */
    public long endTick = Long.MAX_VALUE;
    /** Next channel pulse; {@link Long#MAX_VALUE} = never pulses. */
    public long nextPulseTick = Long.MAX_VALUE;
    public int pulseTicks;

    // ---- cross-entity cascade bookkeeping (design 7) ----
    /**
     * Dependent RUNNERS on other entities that end when this cast does. Always runners: a
     * dependent is only ever registered for a {@code On: Target} install, which is foreign by
     * definition and so never lives in {@code CastState}.
     */
    public Ref<EntityStore>[] depEntity;
    public int[] depRunner;
    public int depCount;

    public boolean isInterruptible() {
        return (flags & FLAG_INTERRUPTIBLE) != 0;
    }

    @Override
    public boolean isEnding() {
        return (flags & FLAG_ENDING) != 0;
    }

    /** Whether this cast was rebuilt from a saved record rather than raised by a press. */
    public boolean isRestored() {
        return (flags & FLAG_RESTORED) != 0;
    }

    public boolean isHeld() {
        return (flags & FLAG_HELD) != 0;
    }

    /** The move this cast is running, or null for an own-plan cast (or a changed program shape). */
    public AbilityProgram.Move move() {
        return program != null ? program.moveRef(moveIndex) : null;
    }

    /** The segment plan being walked: this cast's own when it has one, else the move's. */
    public Segment[] plan()
    {
        if (plan != null) return plan;
        AbilityProgram.Move move = move();
        return move != null ? move.segments : Segment.EMPTY_ARRAY;
    }

    /** The segment currently running, or null when the plan is exhausted/absent. */
    public Segment segment()
    {
        Segment[] segments = plan();
        if (segmentIndex < 0 || segmentIndex >= segments.length) return null;
        return segments[segmentIndex];
    }

    /** Whether the cast is sustaining a channel right now — the external "is it channeling?" query. */
    public boolean isChanneling()
    {
        Segment segment = segment();
        return segment != null && segment.isChannel();
    }

    /** Whether the cast is in its pre-commit HOLD right now. */
    public boolean isCharging()
    {
        Segment segment = segment();
        return segment != null && segment.isCharge();
    }

    /** Whether the cast is in a wind-up right now (the NPC advisor's other question). */
    public boolean isWindingUp()
    {
        Segment segment = segment();
        return segment != null && segment.kind == Segment.KIND_WINDUP;
    }

    /** Snapshots the countdown for a save; endless stays 0, and a finite one never drops below 1. */
    public void refreshSavedRemaining(long tick)
    {
        if (!persistent) return;
        if (endTick == Long.MAX_VALUE)
        {
            savedRemainingTicks = 0;
            return;
        }
        long left = endTick - tick;
        savedRemainingTicks = left > 0 ? (int) Math.min(left, Integer.MAX_VALUE) : 1;
    }

    @Override
    @SuppressWarnings("unchecked")
    public void addDependent(Ref<EntityStore> entity, int runnerId)
    {
        if (depEntity == null)
        {
            depEntity = new Ref[2];
            depRunner = new int[2];
        }
        else if (depCount == depEntity.length)
        {
            depEntity = java.util.Arrays.copyOf(depEntity, depCount * 2);
            depRunner = java.util.Arrays.copyOf(depRunner, depCount * 2);
        }
        depEntity[depCount] = entity;
        depRunner[depCount] = runnerId;
        depCount++;
    }

    /** Pool reset — every field back to its resting value. */
    public void reset()
    {
        id = 0;
        lane = Lanes.NONE;
        band = Lanes.BAND_DEFAULT;
        flags = 0;
        segmentIndex = 0;
        plan = null;
        source = null;
        persistent = false;
        restoreOrdinal = 0;
        savedRemainingTicks = 0;
        chargeStartTick = 0L;
        tiersFired = 0;
        pendingCooldownTicks = -1;
        pendingBetweenTicks = 0L;
        caster = null;
        self = null;
        program = null;
        moveIndex = 0;
        slot = -1;
        level = 1;
        castId = 0L;
        chargeFraction = 1.0f;
        chargeLevel = 0;
        fromTrigger = false;
        seededTarget = null;
        pressOrdinal = -1;
        startTick = 0L;
        endTick = Long.MAX_VALUE;
        nextPulseTick = Long.MAX_VALUE;
        pulseTicks = 0;
        if (depEntity != null) java.util.Arrays.fill(depEntity, 0, depCount, null);
        depCount = 0;
    }

    /** Deep copy for component cloning (engine snapshot paths). */
    public Cast copy()
    {
        Cast copy = new Cast();
        copy.id = id;
        copy.lane = lane;
        copy.band = band;
        copy.flags = flags;
        copy.segmentIndex = segmentIndex;
        copy.plan = plan;
        copy.source = source;
        copy.persistent = persistent;
        copy.restoreOrdinal = restoreOrdinal;
        copy.savedRemainingTicks = savedRemainingTicks;
        copy.chargeStartTick = chargeStartTick;
        copy.tiersFired = tiersFired;
        copy.pendingCooldownTicks = pendingCooldownTicks;
        copy.pendingBetweenTicks = pendingBetweenTicks;
        copy.caster = caster;
        copy.self = self;
        copy.program = program;
        copy.moveIndex = moveIndex;
        copy.slot = slot;
        copy.level = level;
        copy.castId = castId;
        copy.chargeFraction = chargeFraction;
        copy.chargeLevel = chargeLevel;
        copy.fromTrigger = fromTrigger;
        copy.seededTarget = seededTarget;
        copy.pressOrdinal = pressOrdinal;
        copy.startTick = startTick;
        copy.endTick = endTick;
        copy.nextPulseTick = nextPulseTick;
        copy.pulseTicks = pulseTicks;
        if (depCount > 0)
        {
            copy.depEntity = java.util.Arrays.copyOf(depEntity, depCount);
            copy.depRunner = java.util.Arrays.copyOf(depRunner, depCount);
            copy.depCount = depCount;
        }
        return copy;
    }
}
