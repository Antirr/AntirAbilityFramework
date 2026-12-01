package me.antir.abilityframework.builtin.ability3.ui;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * A read-only snapshot of one charge pool — either an ability's slot pool or a single move's
 * pool — for the ability HUDs and the radial wheels to render.
 *
 * <p>Deliberately SIDE-EFFECT FREE. The real gates ({@code AbilityBooks.refillCharges} /
 * {@code isMoveReady}) refill lazily by mutating the book, and they resolve the refill period
 * through an {@code AbilityContext} so a Calculator-form {@code Cooldown.Seconds} reads live
 * caster state. A HUD has no context and runs every few ticks for every player, so refilling
 * from here would advance the pool's timer by a period the cast path never agreed to. Instead
 * this projects the pool forward locally from the raw counters: same arithmetic as
 * {@code refillCharges}, nothing written back. The next genuine cast still does the real
 * refill; the display simply doesn't wait for it.
 */
public final class CooldownView
{
    /** Nothing spent, nothing recovering. */
    public static final CooldownView FULL = new CooldownView(0, 1, 0L, 0L, 0L, 0L);

    /** Charges currently spent (0 = pool full). */
    public final int used;
    /** Pool size; 1 = a plain cooldown. */
    public final int max;
    /** Ticks until the next charge refills; 0 when nothing is recovering. */
    public final long remainingTicks;
    /** The refill period in ticks; 0 = the pool has no cooldown configured. */
    public final long periodTicks;
    /**
     * Ticks until the inter-spend gate opens — a charge is in hand but may not be spent yet;
     * 0 when nothing is gating.
     */
    public final long gateRemainingTicks;
    /** The inter-spend period in ticks; 0 = the pool has no Between configured. */
    public final long gatePeriodTicks;

    private CooldownView(int used, int max, long remainingTicks, long periodTicks,
                         long gateRemainingTicks, long gatePeriodTicks)
    {
        this.used = used;
        this.max = Math.max(1, max);
        this.remainingTicks = remainingTicks;
        this.periodTicks = periodTicks;
        this.gateRemainingTicks = gateRemainingTicks;
        this.gatePeriodTicks = gatePeriodTicks;
    }

    /**
     * Whether a charge is in hand but the inter-spend gate still holds it — pressable in a moment,
     * not now.
     */
    public boolean gated() {
        return hasCharge() && gateRemainingTicks > 0L;
    }

    /**
     * The wait the player is ACTUALLY under, in ticks: the inter-spend gate while charges remain,
     * the refill timer once they are gone, 0 when the ability is pressable.
     *
     * <p>This is what a countdown should read, and reading the refill timer instead is the bug it
     * exists to fix. A three-charge move with an eight-second refill showed "8s" the instant the
     * first charge was spent — while two charges sat in hand and the thing was still castable. The
     * number was true of the pool and false about the player: the eight seconds only ever bites
     * once the last charge is gone.
     */
    public long activeRemainingTicks()
    {
        if (gated()) return gateRemainingTicks;
        return hasCharge() ? 0L : remainingTicks;
    }

    /** {@link #activeRemainingTicks} in seconds — the countdown text. */
    public float activeRemainingSeconds(int tps) {
        return activeRemainingTicks() / (float) Math.max(1, tps);
    }

    /**
     * Whether the player is actually being MADE TO WAIT right now — the test a countdown should
     * appear on, as distinct from {@link #isRecovering()}, which only says the pool is topping
     * itself up in the background and is true of a move you can fire this instant.
     */
    public boolean isBlocking() {
        return activeRemainingTicks() > 0L;
    }

    /** Whether a charge is in hand right now (the pool is not fully spent). */
    public boolean hasCharge() {
        return used < max;
    }

    /** Whether anything is refilling — the one test for "does this deserve a HUD row". */
    public boolean isRecovering() {
        return used > 0 && remainingTicks > 0;
    }

    /** Charges ready to spend. */
    public int ready() {
        return Math.max(0, max - used);
    }

    /** Refill progress of the next charge, 0..1 (1 when nothing is recovering). */
    public float progress()
    {
        if (periodTicks <= 0L || remainingTicks <= 0L) return 1.0f;
        return Math.max(0.0f, Math.min(1.0f, 1.0f - remainingTicks / (float) periodTicks));
    }

    /**
     * How much of the cooldown is STILL TO RUN, 0..1 — the complement of {@link #progress()},
     * and what a darkening sweep wants as its value.
     *
     * <p>Reports 0 while the pool still has a charge in hand: an ability with charges left is
     * castable, so sweeping its tile dark would lie about whether the player can press it. A
     * partly-spent pool shows its countdown text and no sweep.
     */
    public float remainingFraction()
    {
        // A gated charge DOES sweep, and on the gate's own period: the tile is genuinely unpressable
        // for that moment, which is the one thing a sweep is for. Only an ability you could press
        // right now is left clear.
        if (gated())
        {
            if (gatePeriodTicks <= 0L) return 0.0f;
            return Math.max(0.0f, Math.min(1.0f, gateRemainingTicks / (float) gatePeriodTicks));
        }
        if (hasCharge() || !isRecovering()) return 0.0f;
        return 1.0f - progress();
    }

    /** Seconds until the next charge refills. */
    public float remainingSeconds(int tps) {
        return remainingTicks / (float) Math.max(1, tps);
    }

    /**
     * The slot pool for a learned ability, honouring the slot's current-state overrides the
     * same way the activator does (state {@code Cooldown}/{@code Charges} beat the top-level).
     */
    @Nonnull
    public static CooldownView forSlot(@Nonnull ComponentAccessor<EntityStore> access, @Nonnull Ref<EntityStore> ref,
                                       @Nonnull String abilityId, @Nullable AbilityProgram program, int level, long tick, int tps)
    {
        if (program == null || !AbilityBooks.knows(access, ref, abilityId)) return FULL;
        return slotPool(program, AbilityBooks.state(access, ref, abilityId, program.defaultStateName), level, tick, tps,
                AbilityBooks.chargesUsed(access, ref, abilityId), AbilityBooks.nextChargeTick(access, ref, abilityId),
                AbilityBooks.spendGateRemaining(access, ref, abilityId, tick));
    }

    /**
     * The slot pool's SHAPE — size, refill period and inter-spend period — resolved from the
     * program and the ability's current state, then projected over counters the caller read.
     */
    @Nonnull
    private static CooldownView slotPool(@Nonnull AbilityProgram program, String stateName, int level, long tick, int tps,
                                         int used, long nextChargeTick, long gateRemaining)
    {
        AbilityProgram.State state = program.state(stateName);
        var cooldown = state != null && state.cooldownSeconds != null ? state.cooldownSeconds : program.cooldownSeconds;
        int max = state != null && state.maxCharges >= 0
                ? AbilityProgram.chargesAt(state.maxChargesScaled, state.maxCharges, level)
                : AbilityProgram.chargesAt(program.maxChargesScaled, program.maxCharges, level);

        long period = cooldown != null ? Math.max(0L, Math.round(cooldown.get(level) * tps)) : 0L;
        var between = state != null && state.betweenSeconds != null ? state.betweenSeconds : program.betweenSeconds;
        long gatePeriod = between != null ? Math.max(0L, Math.round(between.get(level) * tps)) : 0L;
        return project(used, max, nextChargeTick, period, tick, gateRemaining, gatePeriod);
    }

    /**
     * A single move's pool. Synthetic moves ride the ability's slot pool, so those delegate to
     * {@link #forSlot}; an authored move (including one a talent injected, like the air dash on
     * Combat_Dash) keeps a pool entirely its own — independent of the slot's AND of every
     * sibling move's — which is exactly what earns it its own display row.
     */
    @Nonnull
    public static CooldownView forMove(@Nonnull ComponentAccessor<EntityStore> access, @Nonnull Ref<EntityStore> ref,
                                       @Nonnull String abilityId, @Nullable AbilityProgram program,
                                       @Nullable AbilityProgram.Move move, int level, long tick, int tps)
    {
        if (move == null || program == null || !AbilityBooks.knows(access, ref, abilityId)) return FULL;
        if (move.usesSlotCharges) return forSlot(access, ref, abilityId, program, level, tick, tps);
        return movePool(move, level, tick, tps, AbilityBooks.moveChargesUsed(access, ref, abilityId, move.index),
                AbilityBooks.moveNextChargeTick(access, ref, abilityId, move.index),
                AbilityBooks.moveSpendGateRemaining(access, ref, abilityId, move.index, tick));
    }

    /** The move-pool counterpart of {@link #slotPool}. */
    @Nonnull
    private static CooldownView movePool(@Nonnull AbilityProgram.Move move, int level, long tick, int tps,
                                         int used, long nextChargeTick, long gateRemaining)
    {
        int max = AbilityProgram.chargesAt(move.maxChargesScaled, move.maxCharges, level);
        long period = move.cooldownSeconds != null ? Math.max(0L, Math.round(move.cooldownSeconds.get(level) * tps)) : 0L;
        long gatePeriod = move.betweenSeconds != null ? Math.max(0L, Math.round(move.betweenSeconds.get(level) * tps)) : 0L;
        return project(used, max, nextChargeTick, period, tick, gateRemaining, gatePeriod);
    }

    /**
     * The pool worth showing on an ability's TILE: its slot pool, or — when that is full but one
     * of its moves is recharging — the move furthest from ready. A moves-driven ability (a dash
     * whose air variant a talent injected) carries no slot cooldown at all, so without this its
     * tile would read permanently ready.
     */
    @Nonnull
    public static CooldownView worst(@Nonnull ComponentAccessor<EntityStore> access, @Nonnull Ref<EntityStore> ref,
                                     @Nonnull String abilityId, @Nullable AbilityProgram program, long tick, int tps)
    {
        if (program == null || !AbilityBooks.knows(access, ref, abilityId)) return FULL;

        int level = AbilityBooks.level(access, ref, abilityId, program);
        CooldownView worst = forSlot(access, ref, abilityId, program, level, tick, tps);
        int stateBit = AbilityBooks.stateBit(access, ref, abilityId, program);
        for (AbilityProgram.Move move : program.moves)
        {
            if (!AbilityProgram.inState(move, stateBit)) continue;
            CooldownView moveView = forMove(access, ref, abilityId, program, move, level, tick, tps);
            if (moveView.activeRemainingTicks() > worst.activeRemainingTicks()) worst = moveView;
        }
        return worst;
    }

    /**
     * Walks the pool forward to {@code tick} without touching it — the non-mutating mirror of
     * {@code AbilityBooks.refillCharges}. A zero period can't refill, so it clamps to "recovered"
     * rather than spinning.
     */
    private static CooldownView project(int used, int max, long nextChargeTick, long period, long tick,
                                        long gateRemaining, long gatePeriod)
    {
        // A recovered pool still reports its SIZE — a charge display draws "o o", not one pip,
        // for an idle two-charge move.
        if (used <= 0 || period <= 0L) return new CooldownView(0, max, 0L, period, gateRemaining, gatePeriod);

        long next = nextChargeTick;
        while (used > 0 && next <= tick)
        {
            used--;
            next += period;
        }
        if (used <= 0) return new CooldownView(0, max, 0L, period, gateRemaining, gatePeriod);
        return new CooldownView(used, max, next - tick, period, gateRemaining, gatePeriod);
    }
}
