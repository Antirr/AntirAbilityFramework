package me.antir.abilityframework.builtin.ability.components.runtime.input;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.MovementDirection;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.data.cast.Gestures;
import me.antir.abilityframework.builtin.ability.data.cast.Inputs;
import me.antir.abilityframework.components.PendingAttach;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * Presses whose meaning is not settled on the tick they arrive: gestures, and a key the game also uses
 * for movement. Where {@link InputState} is about keys and bindings, this is about what the entity's
 * inputs and movement add up to over several ticks.
 *
 * <ul>
 * <li><b>Gesture tracks</b>: in-flight tap sequences, one per server-declared {@link Gestures} track.
 *     Button tracks are counted at press time by {@code CastAbilityInteraction}; polled tracks (a crouch
 *     or jump has no interaction behind it) are diffed from the movement bits by {@code GestureSystems}.</li>
 * <li><b>The parked press</b> ({@code PressGateSystems}): a press on a key the game also uses for
 *     movement (dodge doubling as sprint) waits here until the movement shows which one it was.</li>
 * </ul>
 *
 * Attached lazily by any section's writer and never removed, so a dodge press does not move the entity
 * between archetypes. Session-local, no codec.
 */
public final class MovementArbiter implements Component<EntityStore>
{
    /** Far enough back that every window test fails. */
    private static final long NEVER = Long.MIN_VALUE;

    private static final long[] NO_LONGS = new long[0];
    private static final int[] NO_INTS = new int[0];

    @Nullable
    public static ComponentType<EntityStore, MovementArbiter> getComponentType()
    {
        AbilityModule module = AbilityModule.get();
        return module != null ? module.getMovementArbiterComponentType() : null;
    }

    // ======================== POLLED STATE ========================
    /** Masked movement bits as of last tick; the diff is the edge set. */
    private int lastBits;
    /** False until a first reading; suppresses edges for state already held on join. */
    private boolean primed;

    public int lastBits() {
        return this.lastBits;
    }

    public void setLastBits(int bits) {
        this.lastBits = bits;
    }

    public boolean primed() {
        return this.primed;
    }

    public void setPrimed(boolean primed) {
        this.primed = primed;
    }

    // ======================== GESTURE TRACKS ========================
    // Stamps are world ticks; authored second windows are converted against tps at each edge. A reload
    // that changes the track count drops every in-flight sequence (fit).

    /** When the state currently held on each track was entered; {@link #NEVER} when none. */
    private long[] pressedAt = NO_LONGS;
    private long[] lastTapAt = NO_LONGS;
    /**
     * When a sequence that could still grow gives up and fires what it has; {@link #NEVER} when not
     * waiting. Only set while some row wants more taps, so a lone single-tap gesture never defers.
     */
    private long[] resolveAt = NO_LONGS;
    /** Taps in the sequence currently building. */
    private int[] taps = NO_INTS;
    /** Loadout slot of a button track's sequence (taps on different slots do not chain); -1 for polled tracks. */
    private int[] seqSlot = NO_INTS;
    /**
     * Longest single press in the sequence, in ticks, so a tighter row can reject a sequence that
     * contained a press it would call a hold.
     */
    private long[] seqHold = NO_LONGS;

    /**
     * Resizes to the current track count, clearing everything if it moved. Call before any track read.
     *
     * @return whether there is any track at all
     */
    public boolean fit()
    {
        int tracks = Gestures.trackCount();
        if (this.taps.length == tracks) return tracks > 0;

        // The state mask this entity was last seen in no longer describes the new tracks.
        this.primed = false;
        this.lastBits = 0;

        if (tracks == 0)
        {
            this.pressedAt = NO_LONGS;
            this.lastTapAt = NO_LONGS;
            this.resolveAt = NO_LONGS;
            this.seqHold = NO_LONGS;
            this.taps = NO_INTS;
            this.seqSlot = NO_INTS;
            return false;
        }

        this.pressedAt = new long[tracks];
        this.lastTapAt = new long[tracks];
        this.resolveAt = new long[tracks];
        this.seqHold = new long[tracks];
        this.taps = new int[tracks];
        this.seqSlot = new int[tracks];
        Arrays.fill(this.pressedAt, NEVER);
        Arrays.fill(this.lastTapAt, NEVER);
        Arrays.fill(this.resolveAt, NEVER);
        Arrays.fill(this.seqSlot, -1);
        return true;
    }

    public void press(int track, long tick) {
        this.pressedAt[track] = tick;
    }

    public long pressedAt(int track) {
        return this.pressedAt[track];
    }

    /** Closes the open press on a track without touching the sequence it may have contributed to. */
    public void endPress(int track) {
        this.pressedAt[track] = NEVER;
    }

    /**
     * Adds a tap and returns the running count. A tap later than {@code withinTicks} after the last,
     * or on a different slot, starts a fresh sequence.
     *
     * @param slot     the loadout slot for a button track, or -1 for a polled one
     * @param heldFor  ticks this press was down; folded into {@link #seqHold}
     */
    public int tap(int track, long tick, long withinTicks, int slot, long heldFor)
    {
        boolean continues = this.lastTapAt[track] != NEVER
            && tick - this.lastTapAt[track] <= withinTicks
            && this.seqSlot[track] == slot;

        this.taps[track] = continues ? this.taps[track] + 1 : 1;
        this.lastTapAt[track] = tick;
        this.seqSlot[track] = slot;
        this.seqHold[track] = continues ? Math.max(this.seqHold[track], heldFor) : heldFor;
        return this.taps[track];
    }

    public long seqHold(int track) {
        return this.seqHold[track];
    }

    /**
     * {@link Long#MIN_VALUE} when no sequence is building. Anything waiting for the next tap must time
     * from this, since the join window is counted from the last tap.
     */
    public long lastTapAt(int track) {
        return this.lastTapAt[track];
    }

    public int taps(int track) {
        return this.taps[track];
    }

    public int seqSlot(int track) {
        return this.seqSlot[track];
    }

    public void clearSequence(int track)
    {
        this.taps[track] = 0;
        this.lastTapAt[track] = NEVER;
        this.resolveAt[track] = NEVER;
        this.seqSlot[track] = -1;
        this.seqHold[track] = 0L;
    }

    /** Parks a sequence that could still grow. */
    public void waitUntil(int track, long tick) {
        this.resolveAt[track] = tick;
    }

    public long resolveAt(int track) {
        return this.resolveAt[track];
    }

    public boolean isWaiting(int track) {
        return this.resolveAt[track] != NEVER;
    }

    /** Per-tick fast path: unchanged bits and nothing waiting means nothing to do. */
    public boolean anyWaiting()
    {
        for (long at : this.resolveAt)
        {
            if (at != NEVER) return true;
        }
        return false;
    }

    // ======================== THE PARKED PRESS ========================
    // A fully resolved press waiting a few ticks for an InputPolicy verdict: activate or drop silently.
    // Kept off the cast so waiting does not displace the entity's one parked cast. A second press
    // replaces the first, so a client re-running a root while the key is held yields a train whose last
    // press is judged once the key comes up.

    /** Interned; {@link Inputs#NONE} when nothing is parked. */
    private int input = Inputs.NONE;
    /** What the button meant unmodified, so the chord decided at press time is not re-read. */
    private int fallbackInput = Inputs.NONE;
    /**
     * The physical key before gesture or modifier rewrites. Stamped onto the cast so the hold belongs
     * to its button; defaulting it would let any other key's press claim the hold.
     */
    private int button = Inputs.NONE;

    private AbilityKey ability = AbilityKey.NONE;
    private boolean fixed;
    @Nullable
    private String bar;
    private int slot = -1;
    private int moveIndex = -1;

    private boolean inputHeld;
    private int holdCredit;
    private MovementDirection direction = MovementDirection.None;

    /** The judging policy's input id (the registry key). */
    private int policyInput = Inputs.NONE;

    /** The look at press time, so turning during the settle cannot re-steer a committed dash. */
    private boolean aimed;
    private float aimX;
    private float aimY;
    private float aimZ;

    /** Diagnostics only; the verdict is driven by {@link #dueTick}. */
    private long pressTick;
    private long dueTick;
    /** Rungs of the poll ladder still available. */
    private int rungs;

    public boolean hasPress() {
        return this.input != Inputs.NONE;
    }

    /** Parks a press, replacing whatever was waiting (nothing was spent on it, so no teardown). */
    public void park(int input, int fallbackInput, int button, @Nullable AbilityKey ability, boolean fixed,
                     @Nullable String bar, int slot, int moveIndex, boolean inputHeld, int holdCredit,
                     @Nullable MovementDirection direction, int policyInput, long pressTick, long dueTick, int rungs)
    {
        this.pressTick = pressTick;
        this.input = input;
        this.fallbackInput = fallbackInput;
        this.button = button;
        this.ability = ability != null ? ability : AbilityKey.NONE;
        this.fixed = fixed;
        this.bar = bar;
        this.slot = slot;
        this.moveIndex = moveIndex;
        this.inputHeld = inputHeld;
        this.holdCredit = holdCredit;
        this.direction = direction != null ? direction : MovementDirection.None;
        this.policyInput = policyInput;
        this.dueTick = dueTick;
        this.rungs = rungs;
        this.aimed = false;
    }

    /** Only called for a policy that {@code Aim}s. */
    public void takeAim(float x, float y, float z)
    {
        this.aimed = true;
        this.aimX = x;
        this.aimY = y;
        this.aimZ = z;
    }

    /** Leaves the train counter untouched; it belongs to the key. */
    public void clearPress()
    {
        this.input = Inputs.NONE;
        this.ability = AbilityKey.NONE;
        this.bar = null;
        this.moveIndex = -1;
        this.aimed = false;
    }

    /** Adds one rung to the wait; false when none was left. */
    public boolean extend(int ticks)
    {
        if (this.rungs <= 0) return false;

        this.rungs--;
        this.dueTick += Math.max(1, ticks);
        return true;
    }

    public int input() {
        return this.input;
    }

    public int fallbackInput() {
        return this.fallbackInput;
    }

    public int button() {
        return this.button;
    }

    public AbilityKey ability() {
        return this.ability;
    }

    public boolean isFixed() {
        return this.fixed;
    }

    @Nullable
    public String bar() {
        return this.bar;
    }

    public int slot() {
        return this.slot;
    }

    public int moveIndex() {
        return this.moveIndex;
    }

    public boolean inputHeld() {
        return this.inputHeld;
    }

    public int holdCredit() {
        return this.holdCredit;
    }

    public MovementDirection direction() {
        return this.direction;
    }

    public int policyInput() {
        return this.policyInput;
    }

    public long dueTick() {
        return this.dueTick;
    }

    public long pressTick() {
        return this.pressTick;
    }

    public boolean aimed() {
        return this.aimed;
    }

    public float aimX() {
        return this.aimX;
    }

    public float aimY() {
        return this.aimY;
    }

    public float aimZ() {
        return this.aimZ;
    }

    // ======================== THE TRAIN COUNTER ========================
    // Outlives the parked press (a key held while standing never reports sprinting) and lapses on its
    // own clock.

    /** Presses seen in this train, including the one waiting. */
    private int train;
    /** A press on another button starts a fresh count. */
    private int trainInput = Inputs.NONE;
    private long trainExpiry;

    /**
     * Counts a press and returns the train length including it (1 = fresh train). Callers must not
     * count a press the policy refused outright, or a stale train refuses the next real press.
     */
    public int countPress(int input, long tick, int memoryTicks)
    {
        if (this.trainInput != input || tick > this.trainExpiry) this.train = 0;

        this.trainInput = input;
        this.train++;
        this.trainExpiry = tick + Math.max(1, memoryTicks);
        return this.train;
    }

    /** Must be cleared unconditionally on a releasing verdict, or a repeated tap poisons the next press. */
    public void clearCount()
    {
        this.train = 0;
        this.trainInput = Inputs.NONE;
        this.trainExpiry = 0L;
    }

    /** 0 once lapsed. Re-read at the verdict: presses stopped by the allowance never replaced the waiting one. */
    public int countAt(long tick) {
        return tick > this.trainExpiry ? 0 : this.train;
    }

    // ======================== COPY ========================
    @Override
    public Component<EntityStore> clone()
    {
        MovementArbiter copy = new MovementArbiter();
        copy.lastBits = this.lastBits;
        copy.primed = this.primed;

        copy.pressedAt = this.pressedAt.clone();
        copy.lastTapAt = this.lastTapAt.clone();
        copy.resolveAt = this.resolveAt.clone();
        copy.seqHold = this.seqHold.clone();
        copy.taps = this.taps.clone();
        copy.seqSlot = this.seqSlot.clone();

        copy.input = this.input;
        copy.fallbackInput = this.fallbackInput;
        copy.button = this.button;
        copy.ability = this.ability;
        copy.fixed = this.fixed;
        copy.bar = this.bar;
        copy.slot = this.slot;
        copy.moveIndex = this.moveIndex;
        copy.inputHeld = this.inputHeld;
        copy.holdCredit = this.holdCredit;
        copy.direction = this.direction;
        copy.policyInput = this.policyInput;
        copy.aimed = this.aimed;
        copy.aimX = this.aimX;
        copy.aimY = this.aimY;
        copy.aimZ = this.aimZ;
        copy.pressTick = this.pressTick;
        copy.dueTick = this.dueTick;
        copy.rungs = this.rungs;

        copy.train = this.train;
        copy.trainInput = this.trainInput;
        copy.trainExpiry = this.trainExpiry;
        return copy;
    }
}
