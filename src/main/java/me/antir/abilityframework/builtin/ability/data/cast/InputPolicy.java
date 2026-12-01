package me.antir.abilityframework.builtin.ability.data.cast;

import me.antir.abilityframework.builtin.ability.components.runtime.input.MovementArbiter;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.values.Predicate;

import javax.annotation.Nullable;

/**
 * Per-button arbitration before a press becomes a cast, for a key the game also uses for something
 * else. {@code InteractionType.Dodge} is the sprint key: the client reports the same edge for a dodge
 * and a run start, so the press must wait a few ticks and see what the entity did.
 *
 * <ul>
 * <li>A policied press is resolved and gated as normal, then parked on the entity's
 *     {@link MovementArbiter} instead of activated: nothing is spent and the parked-cast slot is
 *     untouched during the settle.</li>
 * <li>Keyed by {@link Inputs} id, so every move binding that button inherits it without opting in.</li>
 * </ul>
 *
 * <pre>
 * // Ability/Inputs/Dodge.json
 * {
 *   "Input":     "Dodge",
 *   "Refuse":    "Moving.Sprinting",
 *   "Still":     "Moving.Idle",
 *   "Settle":    { "Still": 0.20, "Moving": 0.07 },
 *   "Poll":      { "Every": 0.034, "Rungs": 6 },
 *   "Allowance": { "Presses": 4, "Memory": 0.45 },
 *   "Aim":       true
 * }
 * </pre>
 *
 * <ul>
 * <li>{@code Refuse}: predicate that refuses the press, checked at press and at verdict. Absent makes
 *     the policy a pure delay.</li>
 * <li>{@code Still}: predicate choosing the standing branch. From a stop, {@code Settle.Still} is a
 *     fixed wait for the sprint flag to light.</li>
 * <li>{@code Settle.Moving} + {@code Poll}: in motion a tap lights the flag while held, so the moving
 *     branch polls every {@code Every} seconds, up to {@code Rungs} times, until {@code Refuse} clears.</li>
 * <li>{@code Allowance}: a key held standing still never sets the sprint flag, so more than
 *     {@code Presses} within {@code Memory} seconds are refused without parking.</li>
 * <li>{@code Aim}: remember the press-time look for the delayed cast.</li>
 * </ul>
 *
 * @see me.antir.abilityframework.builtin.ability.systems.PressGateSystems
 */
public final class InputPolicy
{
    public static final InputPolicy[] EMPTY_ARRAY = new InputPolicy[0];

    private final String id;
    private final int input;

    @Nullable
    private final Predicate refuse;
    @Nullable
    private final Predicate still;

    private final float settleStill;
    private final float settleMoving;
    private final float poll;
    private final int rungs;

    private final int allowance;
    private final float memory;

    private final boolean aim;

    public InputPolicy(String id, int input, @Nullable Predicate refuse, @Nullable Predicate still,
                       float settleStill, float settleMoving, float poll, int rungs,
                       int allowance, float memory, boolean aim)
    {
        this.id = id;
        this.input = input;
        this.refuse = refuse;
        this.still = still;
        this.settleStill = Math.max(0.0f, settleStill);
        this.settleMoving = Math.max(0.0f, settleMoving);
        this.poll = Math.max(0.0f, poll);
        this.rungs = Math.max(0, rungs);
        this.allowance = Math.max(0, allowance);
        this.memory = Math.max(0.0f, memory);
        this.aim = aim;
    }

    public String id() {
        return this.id;
    }

    public int input() {
        return this.input;
    }

    /**
     * Remember the press-time look: the cast starts ticks after the button, and reading the heading
     * then would ignore the aim.
     */
    public boolean aims() {
        return this.aim;
    }

    public boolean refuses(AbilityContext ctx) {
        return this.refuse != null && this.refuse.test(ctx);
    }

    public boolean isStill(AbilityContext ctx) {
        return this.still != null && this.still.test(ctx);
    }

    public int settleTicks(boolean still, int tps) {
        return ticks(still ? this.settleStill : this.settleMoving, tps);
    }

    /** At least one, or the ladder would not move. */
    public int pollTicks(int tps) {
        return Math.max(1, ticks(this.poll, tps));
    }

    /** Zero is a fixed wait with no ladder. */
    public int rungs() {
        return this.rungs;
    }

    /** 0 disables the cap. */
    public int allowance() {
        return this.allowance;
    }

    /** Must outlast the settle, or a held key re-reads a lapsed counter and passes as a tap. */
    public int memoryTicks(int tps) {
        return ticks(this.memory, tps);
    }

    /** Whether a press needs a pending slot at all. */
    public boolean waits() {
        return this.settleStill > 0.0f || this.settleMoving > 0.0f || this.refuse != null;
    }

    /**
     * Same rounding as {@code AbilityContext.ticks} (nearest, min one for a non-zero window); a
     * different rule would retune every window (0.07s at 30tps is 2 ticks, not 3).
     */
    private static int ticks(float seconds, int tps)
    {
        if (seconds <= 0.0f) return 0;

        int converted = Math.round(seconds * Math.max(1, tps));
        return converted < 1 ? 1 : converted;
    }

    @Override
    public String toString() {
        return "InputPolicy{" + this.id + " on '" + Inputs.name(this.input) + "'}";
    }
}
