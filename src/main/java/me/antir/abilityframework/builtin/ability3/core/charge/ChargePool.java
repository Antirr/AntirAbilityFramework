package me.antir.abilityframework.builtin.ability3.core.charge;


import java.util.Arrays;

/**
 * One lazily-refilled charge pool over a dense index space — the single implementation behind
 * BOTH cooldown levels: {@link me.antir.abilityframework.builtin.ability3.component.book.AbilityCooldowns
 * AbilityCooldowns} holds one pool per ability id (the ability-level
 * cooldown) and one pool per slot indexed by move (the per-move cooldowns).
 *
 * <p>They used to be two hand-parallel copies of this algorithm with a comment asking future
 * readers to keep them in step. They are now one.
 *
 * <p>Design doc 5.1: no per-tick work. {@code used} counts spent charges and {@code nextChargeTick}
 * is the ABSOLUTE world tick the oldest spent charge comes back — the ready check is one compare,
 * and an idle entity costs nothing. {@link #refill} catches the pool up on access.
 *
 * <p>{@code readyEpochMs} is the wall-clock mirror of {@code nextChargeTick}, maintained so a
 * Persistent cooldown can survive a relog (ticks are meaningless across sessions). Only the
 * ability-level pool persists it; move pools carry the array but never save it.
 */
public final class ChargePool
{
    private static final int[] NO_INTS = new int[0];
    private static final long[] NO_LONGS = new long[0];

    private int[] used = NO_INTS;
    private long[] nextChargeTick = NO_LONGS;
    private long[] readyEpochMs = NO_LONGS;
    // Dynamic overrides (the TriggerCooldown verb): the effective refill period and charge cap,
    // set at trigger time and used in place of the caller's static CooldownDef. 0 = unset (the
    // program value wins). Session-local — a relog falls back to the program config.
    private long[] cooldownOverride = NO_LONGS;
    private int[] maxOverride = NO_INTS;
    // Optional inter-spend gate (CooldownDef BetweenSeconds): earliest tick the next charge may be
    // spent even when charges remain — the per-charge "global cooldown". Session-local.
    private long[] nextSpendTick = NO_LONGS;

    public int size() {
        return used.length;
    }

    /** Grows or shrinks to {@code count}, preserving the values that survive. */
    public void resize(int count)
    {
        if (used.length == count) return;
        used = Arrays.copyOf(used, count);
        nextChargeTick = Arrays.copyOf(nextChargeTick, count);
        readyEpochMs = Arrays.copyOf(readyEpochMs, count);
        // Overrides index by the OLD positions; drop them rather than reindex (they re-arm on the
        // next trigger, and a stale period is worse than none).
        cooldownOverride = NO_LONGS;
        maxOverride = NO_INTS;
        nextSpendTick = NO_LONGS;
    }

    /** Drops one index, compacting everything after it down by one. */
    public void removeIndex(int index)
    {
        int count = used.length;
        if (index < 0 || index >= count) return;
        int[] nextUsed = new int[count - 1];
        long[] nextTick = new long[count - 1];
        long[] nextReady = new long[count - 1];
        for (int i = 0, j = 0; i < count; i++)
        {
            if (i == index) continue;
            nextUsed[j] = used[i];
            nextTick[j] = nextChargeTick[i];
            nextReady[j] = readyEpochMs[i];
            j++;
        }
        used = nextUsed;
        nextChargeTick = nextTick;
        readyEpochMs = nextReady;
        cooldownOverride = NO_LONGS;
        maxOverride = NO_INTS;
        nextSpendTick = NO_LONGS;
    }

    /**
     * Catches the pool up: hands back every charge whose refill tick has passed. {@code
     * definedCooldownTicks} is the caller's static period, used only when no dynamic override is
     * armed. Clears the override once the pool is whole again, so the next arm starts clean.
     */
    public void refill(int index, long currentTick, long definedCooldownTicks, int tps)
    {
        long period = effectiveCooldown(index, definedCooldownTicks);
        while (used[index] > 0 && nextChargeTick[index] <= currentTick)
        {
            used[index]--;
            nextChargeTick[index] += Math.max(0, period);
            readyEpochMs[index] += period * 1000L / Math.max(1, tps);
        }
        if (used[index] == 0)
        {
            readyEpochMs[index] = 0;
            clearOverride(index);
        }
    }

    /** Whether a charge is in hand. Call {@link #refill} first. */
    public boolean has(int index, int definedMax) {
        return used[index] < effectiveMax(index, definedMax);
    }

    /** Spends a charge, arming the refill timer if this is the first one out. */
    public void consume(int index, long currentTick, long cooldownTicks, int tps, long betweenTicks)
    {
        if (used[index] == 0)
        {
            nextChargeTick[index] = currentTick + cooldownTicks;
            readyEpochMs[index] = System.currentTimeMillis() + cooldownTicks * 1000L / Math.max(1, tps);
        }
        used[index]++;
        if (betweenTicks > 0) setSpendGate(index, currentTick + betweenTicks);
    }

    /**
     * Arms the pool with a runtime-computed period and cap, then spends a charge — the
     * TriggerCooldown verb. Pair with a {@code Cooldown {Seconds: 0}} that auto-arms nothing and
     * drive the cooldown from Execute: escalating cooldowns keyed off a fired-count var, ammo
     * pools sized at runtime.
     */
    public void trigger(int index, long currentTick, long cooldownTicks, int maxCharges, int tps, long betweenTicks)
    {
        setOverride(index, cooldownTicks, maxCharges);
        consume(index, currentTick, cooldownTicks, tps, betweenTicks);
    }

    /** Whether the inter-spend gate is still closed (a charge remains but can't be spent yet). */
    public boolean spendGateClosed(int index, long currentTick)
    {
        return index >= 0 && index < nextSpendTick.length && currentTick < nextSpendTick[index];
    }

    /** Raw tick the inter-spend gate opens on; 0 when none is armed — a feedback surface. */
    public long nextSpendTick(int index) {
        return index >= 0 && index < nextSpendTick.length ? nextSpendTick[index] : 0L;
    }

    /**
     * Hands back up to {@code count} SPENT charges, as if they had refilled early.
     *
     * <p>The recovery timer is deliberately left alone: a refund grants a charge outright, and the
     * one still recovering carries on toward its own refill from wherever it had got to. Restarting
     * it instead would make a refund quietly PUNISH a pool that was nearly recovered.
     *
     * @return how many were actually given back (0 when the pool was already full)
     */
    public int refund(int index, int count)
    {
        if (index < 0 || index >= used.length || count <= 0) return 0;
        int given = 0;
        while (used[index] > 0 && given < count)
        {
            used[index]--;
            given++;
        }
        if (used[index] == 0)
        {
            readyEpochMs[index] = 0;
            clearOverride(index);
        }
        return given;
    }

    /** Shifts the refill timer by a delta (negative = recovers sooner); no-op when nothing is recovering. */
    public void adjustTimer(int index, long deltaTicks, int tps)
    {
        if (used[index] == 0) return;
        nextChargeTick[index] += deltaTicks;
        readyEpochMs[index] += deltaTicks * 1000L / Math.max(1, tps);
    }

    /** Spent charges — reads RAW, so a display surface can project the pool forward itself. */
    public int used(int index) {
        return index >= 0 && index < used.length ? used[index] : 0;
    }

    /** Raw refill tick of the oldest spent charge. */
    public long nextChargeTick(int index) {
        return index >= 0 && index < nextChargeTick.length ? nextChargeTick[index] : 0;
    }

    /** Ticks until the next charge, 0 when one is in hand — a feedback surface, no side effects. */
    public long remaining(int index, long currentTick)
    {
        if (index < 0 || index >= used.length || used[index] == 0) return 0;
        return Math.max(0, nextChargeTick[index] - currentTick);
    }

    public void clear(int index)
    {
        used[index] = 0;
        readyEpochMs[index] = 0;
    }

    public long readyEpochMs(int index) {
        return index >= 0 && index < readyEpochMs.length ? readyEpochMs[index] : 0;
    }

    public void setReadyEpochMs(int index, long epochMs)
    {
        if (index >= 0 && index < readyEpochMs.length) readyEpochMs[index] = epochMs;
    }

    public void setNextChargeTick(int index, long tick)
    {
        if (index >= 0 && index < nextChargeTick.length) nextChargeTick[index] = tick;
    }

    private long effectiveCooldown(int index, long fallback)
    {
        return index < cooldownOverride.length && cooldownOverride[index] > 0 ? cooldownOverride[index] : fallback;
    }

    private int effectiveMax(int index, int fallback)
    {
        return index < maxOverride.length && maxOverride[index] > 0 ? maxOverride[index] : fallback;
    }

    private void setOverride(int index, long cooldownTicks, int maxCharges)
    {
        if (cooldownOverride.length != used.length)
        {
            cooldownOverride = new long[used.length];
            maxOverride = new int[used.length];
        }
        cooldownOverride[index] = Math.max(0, cooldownTicks);
        maxOverride[index] = Math.max(1, maxCharges);
    }

    private void clearOverride(int index)
    {
        if (index < cooldownOverride.length)
        {
            cooldownOverride[index] = 0;
            maxOverride[index] = 0;
        }
    }

    private void setSpendGate(int index, long tick)
    {
        if (nextSpendTick.length != used.length) nextSpendTick = new long[used.length];
        nextSpendTick[index] = tick;
    }

    // ======================== PERSISTENCE ========================
    /** The raw spent-charge counts, for the owning component's codec. */
    public int[] usedArray() {
        return used;
    }

    /** The raw wall-clock readiness stamps, for the owning component's codec. */
    public long[] readyEpochMsArray() {
        return readyEpochMs;
    }

    /** Restores decoded state; sizes every parallel array to match. */
    public void load(int[] usedValues, long[] readyValues)
    {
        used = usedValues != null ? usedValues : NO_INTS;
        readyEpochMs = readyValues != null && readyValues.length == used.length
            ? readyValues : new long[used.length];
        nextChargeTick = new long[used.length];
        cooldownOverride = NO_LONGS;
        maxOverride = NO_INTS;
        nextSpendTick = NO_LONGS;
    }

    public ChargePool copy()
    {
        ChargePool copy = new ChargePool();
        copy.used = used.clone();
        copy.nextChargeTick = nextChargeTick.clone();
        copy.readyEpochMs = readyEpochMs.clone();
        return copy;
    }
}
