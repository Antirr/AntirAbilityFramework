package me.antir.abilityframework.builtin.ability.data.cooldown;

import it.unimi.dsi.fastutil.ints.IntSet;
import me.antir.abilityframework.data.Tags;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * Every cooldown row an entity owns, and the arithmetic behind them. ECS-free parallel arrays;
 * {@code AbilityCooldownsComponent} holds one and persists it.
 *
 * <p>A row is a pool of charges:
 * <ul>
 * <li>{@code Pool}: casts in hand at once (absent = 1, a plain cooldown).</li>
 * <li>{@code Recover}: seconds for one charge to trickle back (absent = no trickle).</li>
 * <li>{@code Duration}: the main cooldown, run when the pool empties; refills the pool whole.</li>
 * <li>{@code Between}: minimum gap between consecutive spends.</li>
 * </ul>
 *
 * <p>Nothing is ticked: rows store absolute deadlines and {@link #refresh} catches a row up on access.
 */
public final class CooldownPool
{
    /** No lockout running, or no charge trickling. */
    public static final long NEVER = Long.MIN_VALUE;

    private static final int[] NO_INTS = new int[0];
    private static final long[] NO_LONGS = new long[0];
    private static final float[] NO_FLOATS = new float[0];
    private static final boolean[] NO_BOOLS = new boolean[0];
    private static final Tags[] NO_TAGS = new Tags[0];

    // ======================== ROWS ========================
    private int[] keyId = NO_INTS;
    private int count;

    private int[] charges = NO_INTS;
    /** Pool size as of the last arm. */
    private int[] max = NO_INTS;

    // The def, captured at arm time so a row can catch up even when its asset is unloaded. Re-arming
    // never moves a running deadline; only spend, refund and adjust do.
    private int[] durationTicks = NO_INTS;
    private int[] recoverTicks = NO_INTS;
    private int[] betweenTicks = NO_INTS;
    private float[] durationSeconds = NO_FLOATS;
    private float[] recoverSeconds = NO_FLOATS;

    private long[] lockUntilTick = NO_LONGS;
    private long[] nextRecoverTick = NO_LONGS;
    private long[] nextSpendTick = NO_LONGS;

    /** Wall-clock mirrors of the two deadlines above, for persistence (ticks mean nothing across sessions). */
    private long[] lockUntilMs = NO_LONGS;
    private long[] nextRecoverMs = NO_LONGS;

    /** The filter a tag row gates by, or {@link Tags#EMPTY} for an ordinary ability/move row. */
    private Tags[] filter = NO_TAGS;

    // Restore staging: seconds left, already aged by the offline gap, settled by the first refresh.
    private boolean[] pendingRestore = NO_BOOLS;
    private float[] pendingLock = NO_FLOATS;
    private float[] pendingRecover = NO_FLOATS;

    // ======================== ROW ACCESS ========================
    public int size() {
        return this.count;
    }

    public int keyAt(int row) {
        return this.keyId[row];
    }

    /** The row for a key, or -1 when this entity has never spent against it. */
    public int rowOf(int keyId)
    {
        for (int i = 0; i < this.count; i++)
        {
            if (this.keyId[i] == keyId) return i;
        }
        return -1;
    }

    /** The row for a key, appending one when absent. Appending is when idle rows are dropped. */
    public int ensureRow(int keyId, long now)
    {
        int existing = rowOf(keyId);
        if (existing >= 0) return existing;

        if (this.count == this.keyId.length) compactOrGrow(now);

        int row = this.count++;
        this.keyId[row] = keyId;
        this.charges[row] = 0;
        this.max[row] = 0;
        this.durationTicks[row] = 0;
        this.recoverTicks[row] = 0;
        this.betweenTicks[row] = 0;
        this.durationSeconds[row] = 0.0f;
        this.recoverSeconds[row] = 0.0f;
        this.lockUntilTick[row] = NEVER;
        this.nextRecoverTick[row] = NEVER;
        this.nextSpendTick[row] = 0L;
        this.lockUntilMs[row] = 0L;
        this.nextRecoverMs[row] = 0L;
        this.filter[row] = Tags.EMPTY;
        this.pendingRestore[row] = false;
        this.pendingLock[row] = 0.0f;
        this.pendingRecover[row] = 0.0f;
        return row;
    }

    /** Drops the row for a key. Forgetting an ability does this; unslotting one must not. */
    public void forget(int keyId)
    {
        int row = rowOf(keyId);
        if (row >= 0) removeRow(row);
    }

    // ======================== THE CLOCK ========================
    /**
     * Catches a row up to now: settles a restore, expires the lockout, hands back trickled charges.
     * Idempotent; every read below assumes it has just run.
     */
    public void refresh(int row, long now, int tps)
    {
        if (row < 0 || row >= this.count) return;

        if (this.pendingRestore[row])
        {
            this.pendingRestore[row] = false;
            this.lockUntilTick[row] = this.pendingLock[row] > 0.0f ? now + ticks(this.pendingLock[row], tps) : NEVER;
            this.nextRecoverTick[row] = this.pendingRecover[row] > 0.0f ? now + ticks(this.pendingRecover[row], tps) : NEVER;
            this.durationTicks[row] = ticks(this.durationSeconds[row], tps);
            this.recoverTicks[row] = ticks(this.recoverSeconds[row], tps);
            this.nextSpendTick[row] = 0L;
            this.pendingLock[row] = 0.0f;
            this.pendingRecover[row] = 0.0f;
            stampMirrors(row, now, tps);
        }

        long lock = this.lockUntilTick[row];
        if (lock != NEVER)
        {
            if (now < lock) return;
            this.lockUntilTick[row] = NEVER;
            this.lockUntilMs[row] = 0L;
            this.charges[row] = this.max[row];
            this.nextRecoverTick[row] = NEVER;
            this.nextRecoverMs[row] = 0L;
            return;
        }

        long next = this.nextRecoverTick[row];
        if (next == NEVER) return;

        int recover = this.recoverTicks[row];
        while (this.charges[row] < this.max[row] && now >= next)
        {
            this.charges[row]++;
            if (recover <= 0)
            {
                next = NEVER;
                break;
            }
            next += recover;
        }
        boolean full = this.charges[row] >= this.max[row];
        this.nextRecoverTick[row] = full ? NEVER : next;
        this.nextRecoverMs[row] = mirror(this.nextRecoverTick[row], now, tps, System.currentTimeMillis());
    }

    /** Whether a charge can be spent right now. {@link #refresh} first. */
    public boolean ready(int row, long now)
    {
        if (row < 0 || row >= this.count) return true;
        return this.lockUntilTick[row] == NEVER && this.charges[row] > 0 && now >= this.nextSpendTick[row];
    }

    /**
     * Installs the def on a row as a {@code Cooldown} resource spends. A fresh row starts full; a row
     * whose pool grew gains only the difference.
     */
    public void arm(int row, int poolSize, float duration, float recover, float between, @Nullable Tags gates, int tps)
    {
        if (row < 0 || row >= this.count) return;

        int size = Math.max(1, poolSize);
        int previous = this.max[row];
        if (previous <= 0) this.charges[row] = size;
        else if (size > previous) this.charges[row] += size - previous;
        if (this.charges[row] > size) this.charges[row] = size;

        this.max[row] = size;
        this.durationSeconds[row] = Math.max(0.0f, duration);
        this.recoverSeconds[row] = Math.max(0.0f, recover);
        this.durationTicks[row] = ticks(duration, tps);
        this.recoverTicks[row] = ticks(recover, tps);
        this.betweenTicks[row] = ticks(between, tps);
        if (gates != null && !gates.isEmpty()) this.filter[row] = gates;
    }

    /**
     * Spends one charge. Emptying the pool starts the main lockout.
     *
     * <ul>
     * <li>With a {@code Recover} and no {@code Duration}, emptying starts no lockout; the trickle keeps
     *     running.</li>
     * <li>A running trickle keeps its deadline; a spend never restarts it.</li>
     * <li>With neither, a zero-length lockout is armed so the pool comes straight back (a row with no
     *     way back would be dead forever).</li>
     * </ul>
     */
    public void spend(int row, long now, int tps)
    {
        if (row < 0 || row >= this.count) return;

        if (this.charges[row] > 0) this.charges[row]--;
        this.nextSpendTick[row] = this.betweenTicks[row] > 0 ? now + this.betweenTicks[row] : 0L;

        if (this.charges[row] <= 0 && (this.durationTicks[row] > 0 || this.recoverTicks[row] <= 0))
        {
            this.lockUntilTick[row] = now + Math.max(0, this.durationTicks[row]);
            this.nextRecoverTick[row] = NEVER;
        }
        else if (this.nextRecoverTick[row] == NEVER && this.recoverTicks[row] > 0)
        {
            this.nextRecoverTick[row] = now + this.recoverTicks[row];
        }
        stampMirrors(row, now, tps);
    }

    /** Ticks until this row can be spent again; 0 when it can be spent now. A pure read. */
    public long remaining(int row, long now)
    {
        if (row < 0 || row >= this.count) return 0L;

        long lock = this.lockUntilTick[row];
        if (lock != NEVER) return Math.max(0L, lock - now);
        if (this.charges[row] > 0) return Math.max(0L, this.nextSpendTick[row] - now);

        long next = this.nextRecoverTick[row];
        return next == NEVER ? 0L : Math.max(0L, next - now);
    }

    /** Hands back up to {@code amount} spent charges; any refund cancels a running lockout. */
    public int refund(int row, int amount, long now, int tps)
    {
        if (row < 0 || row >= this.count || amount <= 0) return 0;

        int given = 0;
        while (this.charges[row] < this.max[row] && given < amount)
        {
            this.charges[row]++;
            given++;
        }
        if (given > 0 && this.lockUntilTick[row] != NEVER)
        {
            this.lockUntilTick[row] = NEVER;
            this.lockUntilMs[row] = 0L;
            if (this.charges[row] < this.max[row] && this.recoverTicks[row] > 0)
                this.nextRecoverTick[row] = now + this.recoverTicks[row];
        }
        if (given > 0) stampMirrors(row, now, tps);
        return given;
    }

    /** Shifts every deadline on the row by a delta (negative recovers sooner); not a restart. */
    public void adjust(int row, long deltaTicks, long now, int tps)
    {
        if (row < 0 || row >= this.count || deltaTicks == 0L) return;
        if (this.lockUntilTick[row] != NEVER) this.lockUntilTick[row] += deltaTicks;
        if (this.nextRecoverTick[row] != NEVER) this.nextRecoverTick[row] += deltaTicks;
        stampMirrors(row, now, tps);
    }

    // ======================== READS ========================
    public int charges(int row) {
        return row >= 0 && row < this.count ? this.charges[row] : 0;
    }

    public int max(int row) {
        return row >= 0 && row < this.count ? this.max[row] : 0;
    }

    /**
     * The inter-spend gate in ticks, or 0. Never persisted. While charges are in hand,
     * {@link #remaining} counts only this down.
     */
    public int betweenTicks(int row) {
        return row >= 0 && row < this.count ? this.betweenTicks[row] : 0;
    }

    /** The first tag row currently gating an ability with these tags, or -1. */
    public int gatingRow(@Nullable IntSet abilityTags, long now, int tps)
    {
        if (abilityTags == null || abilityTags.isEmpty()) return -1;

        for (int row = 0; row < this.count; row++)
        {
            Tags gates = this.filter[row];
            if (gates.isEmpty() || !gates.containsAny(abilityTags)) continue;
            refresh(row, now, tps);
            if (!ready(row, now)) return row;
        }
        return -1;
    }

    /** Whether the main lockout (as opposed to a trickle) is what this row is waiting on. */
    public boolean locked(int row) {
        return row >= 0 && row < this.count && this.lockUntilTick[row] != NEVER;
    }

    /** Whether the row has nothing left to say and may be dropped. {@link #refresh} first. */
    public boolean idle(int row, long now)
    {
        if (row < 0 || row >= this.count) return true;
        return this.lockUntilTick[row] == NEVER
            && this.nextRecoverTick[row] == NEVER
            && this.charges[row] >= this.max[row]
            && now >= this.nextSpendTick[row];
    }

    // ======================== PERSISTENCE ========================
    /** How many rows would be written: every row with something still running. There is no opt-out. */
    public int savedCount(long nowMs)
    {
        int saved = 0;
        for (int i = 0; i < this.count; i++)
        {
            if (savable(i, nowMs)) saved++;
        }
        return saved;
    }

    public boolean savable(int row, long nowMs) {
        return this.lockUntilMs[row] > nowMs || this.nextRecoverMs[row] > nowMs || chargesAt(row, nowMs) < this.max[row];
    }

    /**
     * The charges this row holds as of {@code nowMs}, counting an already-expired lockout as the
     * refill it is about to become. The save path cannot {@link #refresh} (no world tick); saving the
     * raw "no charges, no lockout" pair would restore a row that never recovers.
     */
    public int chargesAt(int row, long nowMs)
    {
        if (row < 0 || row >= this.count) return 0;
        return this.lockUntilMs[row] != 0L && nowMs >= this.lockUntilMs[row]
            ? this.max[row] : this.charges[row];
    }

    /** Seconds still to run on the main lockout as of {@code nowMs}; 0 when none is. */
    public float lockLeftSeconds(int row, long nowMs) {
        return this.lockUntilMs[row] > nowMs ? (this.lockUntilMs[row] - nowMs) / 1000.0f : 0.0f;
    }

    /** Seconds until the next trickle charge as of {@code nowMs}; 0 when nothing is trickling. */
    public float recoverLeftSeconds(int row, long nowMs) {
        return this.nextRecoverMs[row] > nowMs ? (this.nextRecoverMs[row] - nowMs) / 1000.0f : 0.0f;
    }

    public float durationSeconds(int row) {
        return this.durationSeconds[row];
    }

    public float recoverSeconds(int row) {
        return this.recoverSeconds[row];
    }

    /**
     * Restores one decoded row, aged in seconds by the offline gap. Conversion to ticks is staged for
     * the first {@link #refresh} (decode has no world tick).
     */
    public void load(int keyId, @Nullable String keyName, int charges, int poolSize, float duration,
                     float recover, float lockLeft, float recoverLeft, float offlineSeconds)
    {
        if (keyId == CooldownKeys.UNKNOWN) return;

        int row = ensureRow(keyId, 0L);
        this.max[row] = Math.max(1, poolSize);
        this.charges[row] = Math.clamp(charges, 0, this.max[row]);
        this.durationSeconds[row] = Math.max(0.0f, duration);
        this.recoverSeconds[row] = Math.max(0.0f, recover);
        // A tag row's spelling IS its filter, so it restores what it gates without a second column.
        this.filter[row] = CooldownKeys.filterOf(keyName);

        float lock = lockLeft - offlineSeconds;
        if (lockLeft > 0.0f && lock <= 0.0f)
        {
            // The lockout ran out while they were away, and a lockout ending refills the pool.
            this.charges[row] = this.max[row];
            lock = 0.0f;
            recoverLeft = 0.0f;
        }
        else if (lockLeft <= 0.0f)
        {
            lock = 0.0f;
            float trickle = recoverLeft - offlineSeconds;
            while (trickle <= 0.0f && this.charges[row] < this.max[row] && this.recoverSeconds[row] > 0.0f)
            {
                this.charges[row]++;
                trickle += this.recoverSeconds[row];
            }
            recoverLeft = this.charges[row] >= this.max[row] ? 0.0f : Math.max(0.0f, trickle);

            // Backstop for saves written before chargesAt: nothing pending and no trickle would
            // leave the row dead forever.
            if (this.recoverSeconds[row] <= 0.0f) this.charges[row] = this.max[row];
        }

        this.pendingRestore[row] = true;
        this.pendingLock[row] = Math.max(0.0f, lock);
        this.pendingRecover[row] = Math.max(0.0f, recoverLeft);
    }

    // ======================== INTERNALS ========================
    private void stampMirrors(int row, long now, int tps)
    {
        long nowMs = System.currentTimeMillis();
        this.lockUntilMs[row] = mirror(this.lockUntilTick[row], now, tps, nowMs);
        this.nextRecoverMs[row] = mirror(this.nextRecoverTick[row], now, tps, nowMs);
    }

    /** A tick deadline as wall-clock ms, or 0 for {@link #NEVER}. */
    private static long mirror(long tick, long now, int tps, long nowMs) {
        return tick == NEVER ? 0L : nowMs + (tick - now) * 1000L / Math.max(1, tps);
    }

    /** Seconds to whole ticks, floored at one so an authored non-zero duration never vanishes. */
    private static int ticks(float seconds, int tps)
    {
        if (seconds <= 0.0f) return 0;
        int converted = Math.round(seconds * Math.max(1, tps));
        return converted < 1 ? 1 : converted;
    }

    /** Drops finished rows; grows only when every row still has something to say. */
    private void compactOrGrow(long now)
    {
        for (int i = this.count - 1; i >= 0; i--)
        {
            if (idle(i, now) && !this.pendingRestore[i]) removeRow(i);
        }
        if (this.count < this.keyId.length) return;

        int capacity = this.count == 0 ? 4 : this.count * 2;
        this.keyId = Arrays.copyOf(this.keyId, capacity);
        this.charges = Arrays.copyOf(this.charges, capacity);
        this.max = Arrays.copyOf(this.max, capacity);
        this.durationTicks = Arrays.copyOf(this.durationTicks, capacity);
        this.recoverTicks = Arrays.copyOf(this.recoverTicks, capacity);
        this.betweenTicks = Arrays.copyOf(this.betweenTicks, capacity);
        this.durationSeconds = Arrays.copyOf(this.durationSeconds, capacity);
        this.recoverSeconds = Arrays.copyOf(this.recoverSeconds, capacity);
        this.lockUntilTick = Arrays.copyOf(this.lockUntilTick, capacity);
        this.nextRecoverTick = Arrays.copyOf(this.nextRecoverTick, capacity);
        this.nextSpendTick = Arrays.copyOf(this.nextSpendTick, capacity);
        this.lockUntilMs = Arrays.copyOf(this.lockUntilMs, capacity);
        this.nextRecoverMs = Arrays.copyOf(this.nextRecoverMs, capacity);
        this.filter = Arrays.copyOf(this.filter, capacity);
        this.pendingRestore = Arrays.copyOf(this.pendingRestore, capacity);
        this.pendingLock = Arrays.copyOf(this.pendingLock, capacity);
        this.pendingRecover = Arrays.copyOf(this.pendingRecover, capacity);
    }

    /** Swap-removes a row; row order is never meaningful. */
    private void removeRow(int row)
    {
        int last = --this.count;
        if (row == last) return;
        this.keyId[row] = this.keyId[last];
        this.charges[row] = this.charges[last];
        this.max[row] = this.max[last];
        this.durationTicks[row] = this.durationTicks[last];
        this.recoverTicks[row] = this.recoverTicks[last];
        this.betweenTicks[row] = this.betweenTicks[last];
        this.durationSeconds[row] = this.durationSeconds[last];
        this.recoverSeconds[row] = this.recoverSeconds[last];
        this.lockUntilTick[row] = this.lockUntilTick[last];
        this.nextRecoverTick[row] = this.nextRecoverTick[last];
        this.nextSpendTick[row] = this.nextSpendTick[last];
        this.lockUntilMs[row] = this.lockUntilMs[last];
        this.nextRecoverMs[row] = this.nextRecoverMs[last];
        this.filter[row] = this.filter[last];
        this.pendingRestore[row] = this.pendingRestore[last];
        this.pendingLock[row] = this.pendingLock[last];
        this.pendingRecover[row] = this.pendingRecover[last];
    }

    /** Deep-copies another table over this one. */
    public void copyFrom(CooldownPool source)
    {
        this.count = source.count;
        this.keyId = source.keyId.clone();
        this.charges = source.charges.clone();
        this.max = source.max.clone();
        this.durationTicks = source.durationTicks.clone();
        this.recoverTicks = source.recoverTicks.clone();
        this.betweenTicks = source.betweenTicks.clone();
        this.durationSeconds = source.durationSeconds.clone();
        this.recoverSeconds = source.recoverSeconds.clone();
        this.lockUntilTick = source.lockUntilTick.clone();
        this.nextRecoverTick = source.nextRecoverTick.clone();
        this.nextSpendTick = source.nextSpendTick.clone();
        this.lockUntilMs = source.lockUntilMs.clone();
        this.nextRecoverMs = source.nextRecoverMs.clone();
        this.filter = source.filter.clone();
        this.pendingRestore = source.pendingRestore.clone();
        this.pendingLock = source.pendingLock.clone();
        this.pendingRecover = source.pendingRecover.clone();
    }
}
