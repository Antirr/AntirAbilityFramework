package me.antir.abilityframework.builtin.ability3.component.book;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.codec.LenientLongArrayCodec;
import me.antir.abilityframework.builtin.ability3.core.charge.ChargePool;

import java.util.Arrays;

/**
 * Every cooldown an entity owns, keyed by ability id: the ability-level charge pool (persisted),
 * the per-move pools (session-local), the shared charge bank, and the absolute-tick cadence the
 * trigger systems keep per ability.
 *
 * <p>Was {@code Cooldowns}, held by the old {@code AbilityBook} and indexed by BOOK SLOT — whose own doc
 * called it "a plain state holder, which is what makes promoting it to a real ECS component later
 * a mechanical change rather than a redesign". This is that promotion. The slot indexing is what
 * forced {@code resize}/{@code removeSlot} to be called in lockstep with the book: miss one and a
 * player's cooldowns shift onto different abilities. Rows are addressed by id now, so forgetting an
 * ability is a local edit and nothing else has to know.
 *
 * <p>{@link ChargePool} is deliberately left index-based and untouched — an {@link IdRows} table in
 * front supplies the row. Both pool levels are the same pool class, so the refill/spend/override
 * logic still exists exactly once; a move with no dynamic override is just a 1-charge pool.
 *
 * <p>Absent component = nothing is on cooldown, which is the correct resting answer.
 */
public final class AbilityCooldowns implements Component<EntityStore>
{
    /**
     * The tps passed to MOVE pools. Move cooldowns are session-local — they never persist, so they
     * never read the pool's wall-clock mirror and the value it derives from is irrelevant. Only the
     * ability-level pool passes a real tps, because only it has to survive a relog.
     */
    public static final int MOVE_POOL_TPS = 1;

    private static final boolean[] NO_BOOLS = new boolean[0];
    private static final long[] NO_LONGS = new long[0];

    public static final BuilderCodec<AbilityCooldowns> CODEC;

    private final IdRows rows = new IdRows();
    /** Ability-level pool, indexed by row. The only pool that persists. */
    private final ChargePool abilities = new ChargePool();
    /** Per-move pools, one per row, lazily allocated for abilities that declare Moves. */
    private ChargePool[] moves;
    /** Loaded charge state is provisional until the program's Persistent flag is known. */
    private boolean[] pendingRestore = NO_BOOLS;
    /** Next fire tick per ability for OnTickInterval triggers (0 = fire ASAP). */
    private long[] nextTriggerTick = NO_LONGS;
    /** Next fire tick per (ability, move) for MOVE-level OnTickInterval triggers; lazily allocated. */
    private long[][] moveNextTriggerTick;
    /**
     * Edge state for OnStatThreshold triggers: bit i = the i-th trigger was MEETING its threshold at
     * the last poll. Seeded to -1 ("assume met") so an entity that loads already past a threshold
     * does not spuriously fire — only a genuine unmet->met crossing does.
     */
    private int[] statEdge = new int[0];

    // Native charge bank — the "combo" charge. A player only charges ONE ability at a time, so this
    // is a SINGLE shared value, not per-ability: one move banks it (Chargeable BankCharge) and
    // another spends it. Fraction units. Session-local, lazily decayed on read.
    private float chargeBank;
    private long chargeBankTick;

    public static ComponentType<EntityStore, AbilityCooldowns> getComponentType() {
        return AbilitiesModule.abilityCooldownsType();
    }

    /** Direct pool access for surfaces that want it whole; rows are addressed via {@link #rowOf}. */
    public ChargePool abilities() {
        return abilities;
    }

    /** The pool row for this ability, or -1 when it has never spent anything. */
    public int rowOf(String abilityId) {
        return rows.rowOf(abilityId);
    }

    /** Appends a row for the ability when absent, growing every parallel column with it. */
    private int ensure(String abilityId)
    {
        int row = rows.ensureRow(abilityId);
        if (rows.grew()) fit();
        return row;
    }

    /** Sizes every per-ability column to the row count, preserving what survives. */
    private void fit()
    {
        int count = rows.size();
        abilities.resize(count);
        pendingRestore = Arrays.copyOf(pendingRestore, count);
        nextTriggerTick = Arrays.copyOf(nextTriggerTick, count);
        if (moves != null) moves = Arrays.copyOf(moves, count);
        statEdge = IdRows.fit(statEdge, count, -1);
        // Cadence rows are cheap to rebuild and misalign on a shift; drop them whole.
        moveNextTriggerTick = null;
    }

    /** Drops everything recorded for the ability. No-op when it has no row. */
    public void forget(String abilityId)
    {
        int row = rows.removeRow(abilityId);
        if (row < 0) return;
        int size = rows.size();
        abilities.removeIndex(row);
        pendingRestore = compact(pendingRestore, row);
        nextTriggerTick = compact(nextTriggerTick, row);
        statEdge = IdRows.removeAt(statEdge, row, size + 1);
        if (moves != null)
        {
            ChargePool[] next = new ChargePool[moves.length - 1];
            for (int i = 0, j = 0; i < moves.length && j < next.length; i++)
                if (i != row) next[j++] = moves[i];

            moves = next;
        }
        moveNextTriggerTick = null;
    }

    public boolean isEmpty() {
        return rows.size() == 0 && chargeBank <= 0.0f;
    }

    // ======================== ABILITY-LEVEL POOL ========================

    /**
     * Converts a loaded wall-clock cooldown back to ticks on first use after load (design doc 11):
     * non-persistent cooldowns reset, persistent ones resume with their remaining time. Idempotent
     * and O(1).
     */
    public void restoreAfterLoad(String abilityId, boolean persistent, long currentTick, int tps)
    {
        int row = rows.rowOf(abilityId);
        if (row < 0 || row >= pendingRestore.length || !pendingRestore[row]) return;
        pendingRestore[row] = false;
        if (!persistent)
        {
            abilities.clear(row);
            return;
        }
        long remainingMs = abilities.readyEpochMs(row) - System.currentTimeMillis();
        if (remainingMs <= 0)
        {
            // The next charge (and anything queued behind it) came back while offline; downtime
            // beyond one cooldown is forgiven rather than reconstructed.
            abilities.clear(row);
        }
        else
        {
            abilities.setNextChargeTick(row, currentTick + remainingMs * tps / 1000);
        }
    }

    /** Marks every row holding spent charges as needing a post-load conversion. */
    public void markPendingRestore()
    {
        int count = abilities.size();
        pendingRestore = new boolean[count];
        for (int i = 0; i < count; i++)
            pendingRestore[i] = abilities.used(i) > 0;
    }

    /** Lazy charge refill: no per-tick work, computed on access. */
    public void refillCharges(String abilityId, long currentTick, long cooldownTicks, int tps)
    {
        int row = rows.rowOf(abilityId);
        if (row >= 0) abilities.refill(row, currentTick, cooldownTicks, tps);
    }

    /** Call {@link #refillCharges} first. An ability with no row has spent nothing. */
    public boolean hasCharge(String abilityId, int maxCharges)
    {
        int row = rows.rowOf(abilityId);
        return row < 0 || abilities.has(row, maxCharges);
    }

    public void consumeCharge(String abilityId, long currentTick, long cooldownTicks, int tps, long betweenTicks)
    {
        abilities.consume(ensure(abilityId), currentTick, cooldownTicks, tps, betweenTicks);
    }

    /** Whether the inter-spend gate is still closed (a charge remains but cannot be spent yet). */
    public boolean spendGateClosed(String abilityId, long currentTick)
    {
        int row = rows.rowOf(abilityId);
        return row >= 0 && abilities.spendGateClosed(row, currentTick);
    }

    /**
     * Dynamically arms the cooldown with a runtime-computed refill period and charge cap, storing
     * both so the later gate and refill use them in place of the program's static CooldownDef.
     */
    public void triggerCooldown(String abilityId, long currentTick, long cooldownTicks, int maxCharges, int tps, long betweenTicks)
    {
        abilities.trigger(ensure(abilityId), currentTick, cooldownTicks, maxCharges, tps, betweenTicks);
    }

    /** Shifts the refill timer by a delta (negative = recovers sooner); no-op when nothing recovers. */
    public void adjustChargeTimer(String abilityId, long deltaTicks, int tps)
    {
        int row = rows.rowOf(abilityId);
        if (row >= 0) abilities.adjustTimer(row, deltaTicks, tps);
    }

    /** Hands back up to {@code count} spent charges; returns how many landed. */
    public int refundCharges(String abilityId, int count)
    {
        int row = rows.rowOf(abilityId);
        return row >= 0 ? abilities.refund(row, count) : 0;
    }

    public int chargesUsed(String abilityId)
    {
        int row = rows.rowOf(abilityId);
        return row >= 0 ? abilities.used(row) : 0;
    }

    public long nextChargeTick(String abilityId)
    {
        int row = rows.rowOf(abilityId);
        return row >= 0 ? abilities.nextChargeTick(row) : 0;
    }

    /** Ticks until the inter-spend gate opens (0 = open). */
    public long spendGateRemaining(String abilityId, long currentTick)
    {
        int row = rows.rowOf(abilityId);
        return row >= 0 ? Math.max(0L, abilities.nextSpendTick(row) - currentTick) : 0L;
    }

    // ======================== MOVE-LEVEL POOLS ========================

    /** The ability's move pool, or null when none is allocated (no move has ever been spent). */
    public ChargePool movesOf(String abilityId)
    {
        int row = rows.rowOf(abilityId);
        return moves != null && row >= 0 && row < moves.length ? moves[row] : null;
    }

    /** The ability's move pool, allocating and growing it to {@code moveCount} as needed. */
    public ChargePool ensureMoves(String abilityId, int moveCount)
    {
        int row = ensure(abilityId);
        if (moves == null || moves.length != rows.size())
            moves = Arrays.copyOf(moves != null ? moves : new ChargePool[0], rows.size());
        ChargePool pool = moves[row];
        if (pool == null)
        {
            pool = new ChargePool();
            moves[row] = pool;
        }
        if (pool.size() < moveCount) pool.resize(moveCount);
        return pool;
    }

    /**
     * Whether the move is castable now: refills its pool, then checks a charge is in hand. Move
     * pools are independent of the ability-level pool AND of each other.
     */
    public boolean isMoveReady(String abilityId, int moveIndex, long currentTick,
                               long definedCooldownTicks, int definedMaxCharges)
    {
        ChargePool pool = movesOf(abilityId);
        if (pool == null || moveIndex >= pool.size()) return true;
        pool.refill(moveIndex, currentTick, definedCooldownTicks, MOVE_POOL_TPS);
        if (pool.spendGateClosed(moveIndex, currentTick)) return false;
        return pool.has(moveIndex, definedMaxCharges);
    }

    /** Spends a charge on the move's pool with its static refill period. */
    public void consumeMoveCharge(String abilityId, int moveIndex, int moveCount, long currentTick,
                                  long cooldownTicks, long betweenTicks)
    {
        ensureMoves(abilityId, moveCount).consume(moveIndex, currentTick, cooldownTicks, MOVE_POOL_TPS, betweenTicks);
    }

    /** Dynamically arms the move's cooldown with a runtime period + charge cap. */
    public void triggerMoveCooldown(String abilityId, int moveIndex, int moveCount, long currentTick,
                                    long cooldownTicks, int maxCharges, long betweenTicks)
    {
        ensureMoves(abilityId, moveCount).trigger(moveIndex, currentTick, cooldownTicks, maxCharges, MOVE_POOL_TPS, betweenTicks);
    }

    /** Remaining ticks until the move's next charge (0 when one is in hand). */
    public long moveCooldownRemaining(String abilityId, int moveIndex, long currentTick)
    {
        ChargePool pool = movesOf(abilityId);
        return pool != null ? pool.remaining(moveIndex, currentTick) : 0;
    }

    /**
     * Whether ANY move has a charge recovering — the move-pool twin of asking the ability pool.
     * Needed because the two pools are wholly separate, so anything reasoning about "is this on
     * cooldown" has to ask both or it silently misses every multi-move kit.
     */
    public boolean anyMoveCooling(String abilityId, long currentTick)
    {
        ChargePool pool = movesOf(abilityId);
        if (pool == null) return false;
        for (int move = 0; move < pool.size(); move++)
            if (pool.remaining(move, currentTick) > 0L) return true;
        return false;
    }

    /** Shifts every recovering MOVE timer (negative = recovers sooner). */
    public void adjustMoveChargeTimers(String abilityId, long deltaTicks)
    {
        ChargePool pool = movesOf(abilityId);
        if (pool == null) return;
        for (int move = 0; move < pool.size(); move++)
            pool.adjustTimer(move, deltaTicks, MOVE_POOL_TPS);
    }

    /** Hands back spent charges on EVERY move; returns the total handed back. */
    public int refundMoveCharges(String abilityId, int count)
    {
        ChargePool pool = movesOf(abilityId);
        if (pool == null) return 0;
        int given = 0;
        for (int move = 0; move < pool.size(); move++) given += pool.refund(move, count);
        return given;
    }

    public int moveChargesUsed(String abilityId, int moveIndex)
    {
        ChargePool pool = movesOf(abilityId);
        return pool != null ? pool.used(moveIndex) : 0;
    }

    public long moveNextChargeTick(String abilityId, int moveIndex)
    {
        ChargePool pool = movesOf(abilityId);
        return pool != null ? pool.nextChargeTick(moveIndex) : 0;
    }

    public long moveSpendGateRemaining(String abilityId, int moveIndex, long currentTick)
    {
        ChargePool pool = movesOf(abilityId);
        return pool != null ? Math.max(0L, pool.nextSpendTick(moveIndex) - currentTick) : 0L;
    }

    // ======================== TRIGGER CADENCE ========================

    public long nextTriggerTick(String abilityId)
    {
        int row = rows.rowOf(abilityId);
        return row >= 0 && row < nextTriggerTick.length ? nextTriggerTick[row] : 0;
    }

    public void setNextTriggerTick(String abilityId, long tick)
    {
        nextTriggerTick[ensure(abilityId)] = tick;
    }

    public long moveNextTriggerTick(String abilityId, int moveIndex)
    {
        int row = rows.rowOf(abilityId);
        if (row < 0 || moveNextTriggerTick == null || row >= moveNextTriggerTick.length
            || moveNextTriggerTick[row] == null || moveIndex >= moveNextTriggerTick[row].length) return 0;
        return moveNextTriggerTick[row][moveIndex];
    }

    public void setMoveNextTriggerTick(String abilityId, int moveIndex, int moveCount, long tick)
    {
        int row = ensure(abilityId);
        int count = rows.size();
        if (moveNextTriggerTick == null || moveNextTriggerTick.length != count)
            moveNextTriggerTick = new long[count][];
        if (moveNextTriggerTick[row] == null || moveNextTriggerTick[row].length < moveCount)
            moveNextTriggerTick[row] = Arrays.copyOf(
                moveNextTriggerTick[row] != null ? moveNextTriggerTick[row] : NO_LONGS, moveCount);
        moveNextTriggerTick[row][moveIndex] = tick;
    }

    /** Per-ability OnStatThreshold edge bitmask; -1 ("assume met") for an ability with no row. */
    public int statEdgeMask(String abilityId)
    {
        int row = rows.rowOf(abilityId);
        return row >= 0 && row < statEdge.length ? statEdge[row] : -1;
    }

    public void setStatEdgeMask(String abilityId, int mask)
    {
        statEdge[ensure(abilityId)] = mask;
    }

    // ======================== CHARGE BANK ========================

    /**
     * Current banked charge (fraction), decayed from the tick it was last SET.
     *
     * <p>{@code holdSeconds} is a grace during which a freshly banked charge does not decay at all.
     * Without one the TOP tier is a zero-width band: a full bank means "charge seconds == the last
     * threshold exactly", and since decay begins on the same tick the value was written, the top
     * tier can be occupied for one tick and never observed.
     *
     * <p>The read is PURE — it derives from the set-tick rather than decaying in place and
     * re-stamping, so repeated reads within a tick are idempotent.
     */
    public float chargeBank(long currentTick, int tps, float decayPerSecond, float holdSeconds)
    {
        if (chargeBank <= 0.0f || decayPerSecond <= 0.0f) return chargeBank;
        float elapsed = Math.max(0L, currentTick - chargeBankTick) / (float) Math.max(1, tps);
        float decaying = Math.max(0.0f, elapsed - Math.max(0.0f, holdSeconds));
        return Math.max(0.0f, chargeBank - decaying * decayPerSecond);
    }

    /** Sets the banked charge (clamped to &gt;= 0); the caller caps to the charging ability's Max. */
    public void setChargeBank(float fraction, long currentTick)
    {
        chargeBank = Math.max(0.0f, fraction);
        chargeBankTick = currentTick;
    }

    // ======================== HOUSEKEEPING ========================

    private static boolean[] compact(boolean[] source, int skip)
    {
        if (skip < 0 || skip >= source.length) return source;
        boolean[] next = new boolean[source.length - 1];
        for (int i = 0, j = 0; i < source.length; i++)
            if (i != skip) next[j++] = source[i];

        return next;
    }

    private static long[] compact(long[] source, int skip)
    {
        if (skip < 0 || skip >= source.length) return source;
        long[] next = new long[source.length - 1];
        for (int i = 0, j = 0; i < source.length; i++)
            if (i != skip) next[j++] = source[i];

        return next;
    }

    /** Decode hook: size every parallel column around the persisted arrays, then stage the restore. */
    private void normalize()
    {
        fit();
        markPendingRestore();
        // markPendingRestore sizes off the pool, which fit() has already trued up to the row count.
        pendingRestore = Arrays.copyOf(pendingRestore, rows.size());
    }

    @Override
    public Component<EntityStore> clone()
    {
        AbilityCooldowns copy = new AbilityCooldowns();
        copy.rows.load(rows);
        ChargePool pool = abilities.copy();
        copy.abilities.load(pool.usedArray(), pool.readyEpochMsArray());
        copy.pendingRestore = pendingRestore.clone();
        copy.nextTriggerTick = new long[nextTriggerTick.length];
        copy.statEdge = statEdge.clone();
        // Session-local state (move pools, move cadence, bank) is intentionally dropped, exactly as
        // a relog drops it.
        return copy;
    }

    static
    {
        CODEC = BuilderCodec.builder(AbilityCooldowns.class, AbilityCooldowns::new)
            .append(new KeyedCodec<>("Ids", Codec.STRING_ARRAY), (c, v) -> c.rows.setIds(v), c -> c.rows.ids())
            .documentation("Ability ids this component records cooldowns for; the key column for ChargesUsed/ChargeReadyAtMs.").add()
            .append(new KeyedCodec<>("ChargesUsed", Codec.INT_ARRAY),
                (c, v) -> c.abilities.load(v, c.abilities.readyEpochMsArray()), c -> c.abilities.usedArray())
            .documentation("Saved spent charges; restored only for Persistent cooldowns (design doc 11).").add()
            // Lenient: the disk round-trip minimizes zero longs to INT32, which the engine's strict
            // LONG_ARRAY decode rejects — that bricked a player's save once. Do not swap this back.
            .append(new KeyedCodec<>("ChargeReadyAtMs", LenientLongArrayCodec.INSTANCE),
                (c, v) -> c.abilities.load(c.abilities.usedArray(), v), c -> c.abilities.readyEpochMsArray())
            .documentation("Wall-clock readiness of the next charge (absolute->relative conversion happens on first use).").add()
            .afterDecode(AbilityCooldowns::normalize)
            .build();
    }
}
