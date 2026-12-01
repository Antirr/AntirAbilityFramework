package me.antir.abilityframework.builtin.ability3.core.dispatch;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.core.triggers.OnMovementStateTrigger;

/**
 * Transient per-entity memory for the movement-state edge detector ({@code MovementStateSystem}):
 * the previous tick's {@link Variants} movement mask, plus press/tap bookkeeping for each
 * distinct SET of states the entity's doors watch. Lazily attached, never persisted — a relog
 * re-primes from the first observed mask so joining mid-sprint doesn't fire an Enter.
 *
 * <p>Bookkeeping is keyed by the door's state MASK, not by a single state, because an
 * omnidirectional movement-key door watches a union (Walking|Running|Sprinting) and must treat
 * the engine handing off one tier to another as continuous, not as a release and a new press.
 *
 * <p>Time is a local accumulator of tick deltas rather than wall-clock: the edges are all
 * relative ("released within 0.25s of pressing"), so a monotonic per-entity clock is both
 * cheaper than a resource read and immune to server clock steps.
 *
 * <p>Travel is tracked the same way and for the same reason: as a squared distance from where the
 * press began, kept as a running MAXIMUM so a round trip inside a tap window cannot read as
 * standing still. Squared throughout — the door's threshold is squared once at link instead.
 */
public final class MovementStateWatch implements Component<EntityStore>
{
    private static final int EDGES = OnMovementStateTrigger.Edge.values().length;
    /** Distinct watched sets tracked per entity; beyond this the least-recently-touched is recycled. */
    private static final int SETS = 4;
    /** Sentinel meaning "never happened" — far enough back that any window test fails. */
    private static final double NEVER = Double.NEGATIVE_INFINITY;

    /** Movement mask seen last tick; the diff against it IS the edge set. */
    private int lastBits;
    /** False until the first observed mask has been recorded (suppresses join-time edges). */
    private boolean primed;
    /** Monotonic seconds since this watch attached. */
    private double now;

    /** Which state-set each tracking slot belongs to; 0 = free. */
    private final int[] setMask = new int[SETS];
    /** Local clock reading when each slot was last touched, for recycling. */
    private final double[] touchedAt = new double[SETS];

    private final double[] enteredAt = new double[SETS];
    private final double[] lastTapAt = new double[SETS];
    /** Taps accumulated in the sequence currently building, 0 when none is open. */
    private final int[] tapCount = new int[SETS];
    /**
     * When an open sequence must resolve because no further tap can join it; {@link #NEVER}
     * when nothing is pending. Set only while some armed door still wants MORE taps than have
     * arrived, so a lone single-tap door never defers.
     */
    private final double[] resolveAt = new double[SETS];
    /** Per set AND edge: a release stamps Exit and Tap independently, so one can't debounce the other. */
    private final double[] lastFireAt = new double[SETS * EDGES];

    /**
     * True while any door on this entity carries a {@code MaxDrift}. Recomputed on every state
     * change (before any press can open), and the sole gate on the per-tick position sampling —
     * an entity whose book never asks about travel pays nothing for the feature.
     */
    private boolean driftWatched;
    /** Position at the start of each slot's open press; {@code tracking} says whether it's real. */
    private final double[] startX = new double[SETS];
    private final double[] startY = new double[SETS];
    private final double[] startZ = new double[SETS];
    /** Whether a start position was captured for the press currently open on each slot. */
    private final boolean[] tracking = new boolean[SETS];
    /** Furthest the entity has been from the start of the open press, SQUARED (no roots on the tick path). */
    private final double[] pressDrift = new double[SETS];
    /** Worst {@link #pressDrift} across the presses of the sequence currently building, squared. */
    private final double[] seqDrift = new double[SETS];

    public MovementStateWatch()
    {
        java.util.Arrays.fill(enteredAt, NEVER);
        java.util.Arrays.fill(lastTapAt, NEVER);
        java.util.Arrays.fill(resolveAt, NEVER);
        java.util.Arrays.fill(touchedAt, NEVER);
        java.util.Arrays.fill(lastFireAt, NEVER);
    }

    public static ComponentType<EntityStore, MovementStateWatch> getComponentType() {
        return AbilitiesModule.get().getMovementStateWatchComponentType();
    }

    /**
     * The tracking slot for a watched set, claiming a free one on first sight. When all slots
     * are taken the stalest is recycled — an entity would need doors on five distinct state
     * SETS to reach that, and the cost is one missed sequence on the evicted set.
     */
    public int slotFor(int mask)
    {
        int free = -1;
        int stalest = 0;
        for (int i = 0; i < SETS; i++)
        {
            if (setMask[i] == mask) { touchedAt[i] = now; return i; }
            if (setMask[i] == 0 && free < 0) free = i;
            if (touchedAt[i] < touchedAt[stalest]) stalest = i;
        }
        int slot = free >= 0 ? free : stalest;
        setMask[slot] = mask;
        touchedAt[slot] = now;
        enteredAt[slot] = NEVER;
        lastTapAt[slot] = NEVER;
        resolveAt[slot] = NEVER;
        tapCount[slot] = 0;
        tracking[slot] = false;
        pressDrift[slot] = 0.0;
        seqDrift[slot] = 0.0;
        for (int e = 0; e < EDGES; e++) lastFireAt[slot * EDGES + e] = NEVER;
        return slot;
    }

    /** Advances the local clock and returns the new reading. */
    public double advance(float deltaTime)
    {
        now += deltaTime;
        return now;
    }

    public double now() {
        return now;
    }

    public int lastBits() {
        return lastBits;
    }

    public void setLastBits(int bits)
    {
        lastBits = bits;
    }

    public boolean primed() {
        return primed;
    }

    public void setPrimed(boolean primed)
    {
        this.primed = primed;
    }

    public double enteredAt(int slot) {
        return enteredAt[slot];
    }

    public void setEnteredAt(int slot, double at)
    {
        enteredAt[slot] = at;
    }

    /** Ends the open press on a slot — the sampler stops following it until it is entered again. */
    public void endPress(int slot)
    {
        enteredAt[slot] = NEVER;
        tracking[slot] = false;
    }

    /** True while any slot holds an open press, i.e. while there is anything to sample. */
    public boolean anyPressed()
    {
        for (int i = 0; i < SETS; i++)
            if (enteredAt[i] != NEVER) return true;
        return false;
    }

    public boolean driftWatched() {
        return driftWatched;
    }

    public void setDriftWatched(boolean driftWatched)
    {
        this.driftWatched = driftWatched;
    }

    /** Anchors a slot's press at the current position; drift is measured from here. */
    public void startPress(int slot, double x, double y, double z)
    {
        startX[slot] = x;
        startY[slot] = y;
        startZ[slot] = z;
        tracking[slot] = true;
        pressDrift[slot] = 0.0;
    }

    /**
     * Folds one position sample into a slot's press and returns the running worst squared drift.
     * Tracking the MAXIMUM rather than the endpoint is what makes the guard honest: a player who
     * steps out and back inside a 0.25s tap window has still moved.
     */
    public double observePress(int slot, double x, double y, double z)
    {
        if (!tracking[slot]) return 0.0;
        double dx = x - startX[slot];
        double dy = y - startY[slot];
        double dz = z - startZ[slot];
        double d2 = dx * dx + dy * dy + dz * dz;
        if (d2 > pressDrift[slot]) pressDrift[slot] = d2;
        return pressDrift[slot];
    }

    /** Worst squared drift of the presses making up the sequence currently building. */
    public double seqDrift(int slot) {
        return seqDrift[slot];
    }

    public void setSeqDrift(int slot, double drift)
    {
        seqDrift[slot] = drift;
    }

    public double lastTapAt(int slot) {
        return lastTapAt[slot];
    }

    public void setLastTapAt(int slot, double at)
    {
        lastTapAt[slot] = at;
    }

    public int tapCount(int slot) {
        return tapCount[slot];
    }

    public void setTapCount(int slot, int count)
    {
        tapCount[slot] = count;
    }

    /** {@link #NEVER} when no sequence is waiting to resolve. */
    public double resolveAt(int slot) {
        return resolveAt[slot];
    }

    public void setResolveAt(int slot, double at)
    {
        resolveAt[slot] = at;
    }

    public void clearResolveAt(int slot)
    {
        resolveAt[slot] = NEVER;
    }

    /** The set a tracking slot belongs to, 0 when unclaimed. */
    public int setMask(int slot) {
        return setMask[slot];
    }

    public static int sets() {
        return SETS;
    }

    /** True while any set has a tap sequence awaiting resolution (the per-tick fast path). */
    public boolean hasPending()
    {
        for (int i = 0; i < SETS; i++)
            if (resolveAt[i] != NEVER) return true;
        return false;
    }

    public double lastFireAt(int slot, int edgeOrdinal) {
        return lastFireAt[slot * EDGES + edgeOrdinal];
    }

    public void setLastFireAt(int slot, int edgeOrdinal, double at)
    {
        lastFireAt[slot * EDGES + edgeOrdinal] = at;
    }

    @Override
    public Component<EntityStore> clone()
    {
        MovementStateWatch copy = new MovementStateWatch();
        copy.lastBits = lastBits;
        copy.primed = primed;
        copy.now = now;
        copy.driftWatched = driftWatched;
        System.arraycopy(startX, 0, copy.startX, 0, SETS);
        System.arraycopy(startY, 0, copy.startY, 0, SETS);
        System.arraycopy(startZ, 0, copy.startZ, 0, SETS);
        System.arraycopy(tracking, 0, copy.tracking, 0, SETS);
        System.arraycopy(pressDrift, 0, copy.pressDrift, 0, SETS);
        System.arraycopy(seqDrift, 0, copy.seqDrift, 0, SETS);
        System.arraycopy(setMask, 0, copy.setMask, 0, SETS);
        System.arraycopy(touchedAt, 0, copy.touchedAt, 0, SETS);
        System.arraycopy(enteredAt, 0, copy.enteredAt, 0, SETS);
        System.arraycopy(lastTapAt, 0, copy.lastTapAt, 0, SETS);
        System.arraycopy(tapCount, 0, copy.tapCount, 0, SETS);
        System.arraycopy(resolveAt, 0, copy.resolveAt, 0, SETS);
        System.arraycopy(lastFireAt, 0, copy.lastFireAt, 0, SETS * EDGES);
        return copy;
    }
}
