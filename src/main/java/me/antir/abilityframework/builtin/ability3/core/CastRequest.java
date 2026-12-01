package me.antir.abilityframework.builtin.ability3.core;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import me.antir.abilityframework.builtin.ability3.core.dispatch.SlotRegistry;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;

/**
 * One request to cast something — what the funnel's overload chains became.
 *
 * <p>{@link AbilityActivator} used to expose three entry points with ten positional parameters
 * between them ({@code activate}, {@code castMove}, {@code activateFork}), each carrying its own
 * copy of the same spine: precheck, buffer a busy lane, fizzle and run OnFail, acquire a context,
 * resolve the charge, run the gate, commit the cooldown, stamp ACTIVATE, start the timeline,
 * write back the bank, announce. They differed in FOUR things, and all four are fields here:
 * {@link #kind} (which precheck applies and how the cast terminates), {@link #moveIndex},
 * the cooldown scope (read off the resolved move's own {@code usesSlotCharges}) and whether the
 * cast announces.
 *
 * <p>Built by constructor + attach rather than by argument position — the mandatory half (who is
 * casting, and what) is the constructor; everything else is an opt-in that defaults to the plain
 * manual press.
 *
 * <pre>{@code
 * new CastRequest(store, commandBuffer, caster, "arcane_pull_orb")
 *     .move(3)
 *     .door(AbilityActivator.Door.HELD)
 *     .charge(heldSeconds)
 *     .ordinal(pressOrdinal)
 * }</pre>
 */
public final class CastRequest
{
    /**
     * Which of the three shapes this is — the discriminator that used to be the method name.
     */
    public enum Kind
    {
        /**
         * The ability's own TIMELINE: the synthetic main move, or the hint-advanced combo stage
         * for {@link #pressOrdinal}. Gated at ability level (passive, learned, slot cooldown).
         */
        ABILITY,
        /**
         * One authored MOVE at {@link #moveIndex}. Gated at move level (state-usable, the move's
         * own cooldown, and a pure probe of its leading gate actions).
         */
        MOVE,
        /**
         * A channel's FORK, run as a one-shot beside the running channel: no lane, no buffering,
         * and any windup/channel on the fork ability is IGNORED so the host channel is never
         * contended.
         */
        FORK
    }

    // ---- the mandatory half ----
    public final Store<EntityStore> store;
    public final CommandBuffer<EntityStore> commandBuffer;
    /**
     * Who is casting. The caster's ability data is REACHED THROUGH this ref rather than carried:
     * the request used to hold an {@code AbilityBook} (since deleted) beside the store that resolves it, which
     * meant a stale book could outlive the components it mirrored. Read through
     * {@link AbilityBooks} with {@link #store}
     * (or {@link #commandBuffer} when attaching).
     */
    public final Ref<EntityStore> caster;
    public final String abilityId;

    // ---- the opt-in half ----
    public Kind kind = Kind.ABILITY;
    /** Authored move index; -1 = resolve from the timeline. Meaningful for {@link Kind#MOVE}. */
    public int moveIndex = -1;
    public AbilityActivator.Door door = AbilityActivator.Door.MANUAL;
    /** Held-input seconds; -1 = the door supplied no hold. */
    public float chargeSeconds = -1.0f;
    /** Target seeded by the door (the attacker, the volume's occupant); null = none. */
    public Ref<EntityStore> seededTarget;
    /**
     * An item-bound cast that skips the learned/unlock gate: NOT_LEARNED, the {@code isCastable}
     * bits and policy suppression are bypassed, so a weapon's ability fires regardless of the
     * caster's book. Everything universal still applies.
     */
    public boolean forced;
    /** Input-slot ordinal the press came from; drives combo hints and hold bookkeeping. */
    public int pressOrdinal = SlotRegistry.NONE;

    public CastRequest(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                       Ref<EntityStore> caster, String abilityId)
    {
        this.store = store;
        this.commandBuffer = commandBuffer;
        this.caster = caster;

        this.abilityId = abilityId;
    }

    /** Casts the authored move at {@code index} instead of the ability's timeline. */
    public CastRequest move(int index)
    {
        this.kind = Kind.MOVE;
        this.moveIndex = index;
        return this;
    }

    /** Runs as a channel FORK — one-shot, no lane, timeline ignored. */
    public CastRequest fork()
    {
        this.kind = Kind.FORK;
        return this;
    }

    public CastRequest door(AbilityActivator.Door door)
    {
        this.door = door;
        return this;
    }

    public CastRequest charge(float seconds)
    {
        this.chargeSeconds = seconds;
        return this;
    }

    public CastRequest target(Ref<EntityStore> seededTarget)
    {
        this.seededTarget = seededTarget;
        return this;
    }

    public CastRequest forced(boolean forced)
    {
        this.forced = forced;
        return this;
    }

    public CastRequest ordinal(int pressOrdinal)
    {
        this.pressOrdinal = pressOrdinal;
        return this;
    }

    // ---- derived questions the funnel asks ----

    /** Whether this request buffers a lane rejection rather than losing it (design 5.3, step 7). */
    public boolean buffers() {
        return kind != Kind.FORK && door == AbilityActivator.Door.MANUAL;
    }

    /**
     * Whether a successful cast announces itself. Trigger-door casts stay silent so reactive
     * listeners never see a cadence (a move-level OnTickInterval) as a press.
     */
    public boolean announces() {
        return door != AbilityActivator.Door.TRIGGER;
    }

    /** Whether the door supplied a held input at all. */
    public boolean held() {
        return chargeSeconds >= 0.0f;
    }
}
