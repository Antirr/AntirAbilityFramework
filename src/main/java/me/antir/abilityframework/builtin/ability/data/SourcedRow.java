package me.antir.abilityframework.builtin.ability.data;

import me.antir.abilityframework.builtin.ability.components.AbilityBlockingComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityModsComponent;
import me.antir.abilityframework.builtin.ability.components.ValueOverridesComponent;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * A source-keyed row with an optional deadline, shared by {@link AbilityBlockingComponent},
 * {@link AbilityModsComponent} and {@link ValueOverridesComponent}. Immutable, so a component can
 * share its array and replace it on write. {@link #until} (world ticks) is authoritative at runtime;
 * {@link #untilMs} exists for the codec.
 */
public abstract class SourcedRow<R extends SourcedRow<R>>
{
    public final String source;
    final long until;
    final long untilMs;
    /** Seconds left as restored from disk, before a tick existed to turn them into a deadline. */
    final float pendingSeconds;
    public final boolean persist;

    public SourcedRow(String source, long until, long untilMs, float pendingSeconds, boolean persist)
    {
        this.source = source;
        this.until = until;
        this.untilMs = untilMs;
        this.pendingSeconds = pendingSeconds;
        this.persist = persist;
    }

    /** Who placed or granted this; the key that replaces or lifts it. */
    public String source() {
        return this.source;
    }

    /** Absolute world tick this lapses on; 0 = held until something lifts it. */
    public long until() {
        return this.until;
    }

    public boolean isPending() {
        return this.pendingSeconds > 0.0f;
    }

    public boolean lapsed(long tick) {
        return this.until > 0L && tick >= this.until;
    }

    /** Ticks until this lapses; 0 for an indefinite row, which never does. */
    public long remaining(long tick) {
        return this.until > 0L ? Math.max(0L, this.until - tick) : 0L;
    }

    /** Seconds left as of a wall-clock instant; 0 for an indefinite row. */
    public float secondsLeft(long nowMs) {
        return this.untilMs > 0L ? Math.max(0.0f, (this.untilMs - nowMs) / 1000.0f) : 0.0f;
    }

    /** This row with a live deadline in place of its restored seconds. */
    public abstract R withDeadline(long until, long untilMs);

    @SuppressWarnings("unchecked")
    R resolved(long tick, int tps, long nowMs)
    {
        if (!isPending()) return (R) this;
        return withDeadline(tick + ticks(this.pendingSeconds, tps), nowMs + (long) (this.pendingSeconds * 1000.0f));
    }

    /** A persisted indefinite row always; a timed one only while it has time left to write. */
    boolean savable(long nowMs) {
        return this.persist && (this.untilMs <= 0L ? this.pendingSeconds <= 0.0f : secondsLeft(nowMs) > 0.0f);
    }

    // ======================== ROW ARRAYS ========================
    /** Whole ticks covering {@code seconds}, at least one. */
    public static long ticks(float seconds, int tps) {
        return Math.max(1L, (long) Math.ceil(seconds * Math.max(1, tps)));
    }

    /** Seconds between a save's wall clock and now; 0 when the save carried none. */
    public static float offlineSeconds(long savedAtMs) {
        return savedAtMs > 0L ? Math.max(0L, System.currentTimeMillis() - savedAtMs) / 1000.0f : 0.0f;
    }

    public static int indexOf(SourcedRow<?>[] rows, @Nullable String source)
    {
        for (int i = 0; i < rows.length; i++)
        {
            if (rows[i].source.equals(source)) return i;
        }
        return -1;
    }

    /** A copy with {@code row} replacing the row of its source, or appended when the source had none. */
    public static <R extends SourcedRow<R>> R[] put(R[] rows, R row)
    {
        int at = indexOf(rows, row.source);
        R[] next = at >= 0 ? rows.clone() : Arrays.copyOf(rows, rows.length + 1);
        next[at >= 0 ? at : rows.length] = row;
        return next;
    }

    public static <R> R[] without(R[] rows, int index, R[] empty)
    {
        if (rows.length == 1) return empty;

        R[] out = Arrays.copyOf(rows, rows.length - 1);
        System.arraycopy(rows, index + 1, out, index, out.length - index);
        return out;
    }

    /** The rows not lapsed at {@code tick}; the same array when none has. */
    public static <R extends SourcedRow<R>> R[] live(R[] rows, long tick, R[] empty)
    {
        int live = 0;
        for (R row : rows)
        {
            if (!row.lapsed(tick)) live++;
        }
        if (live == rows.length) return rows;
        if (live == 0) return empty;

        R[] kept = Arrays.copyOf(rows, live);
        for (int i = 0, at = 0; i < rows.length; i++)
        {
            if (!rows[i].lapsed(tick)) kept[at++] = rows[i];
        }
        return kept;
    }

    /** Restored seconds turned into tick deadlines; null when no row was pending. */
    @Nullable
    public static <R extends SourcedRow<R>> R[] restored(R[] rows, long tick, int tps)
    {
        long nowMs = System.currentTimeMillis();
        R[] resolved = null;
        for (int i = 0; i < rows.length; i++)
        {
            if (!rows[i].isPending()) continue;
            if (resolved == null) resolved = rows.clone();
            resolved[i] = rows[i].resolved(tick, tps, nowMs);
        }
        return resolved;
    }

    /** The rows a save at {@code nowMs} writes. */
    public static <R extends SourcedRow<R>> R[] savable(R[] rows, long nowMs, R[] empty)
    {
        int keep = 0;
        for (R row : rows)
        {
            if (row.savable(nowMs)) keep++;
        }
        if (keep == 0) return empty;

        R[] saved = Arrays.copyOf(rows, keep);
        for (int i = 0, at = 0; i < rows.length && at < keep; i++)
        {
            if (rows[i].savable(nowMs)) saved[at++] = rows[i];
        }
        return saved;
    }
}
