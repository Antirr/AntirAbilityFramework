package me.antir.abilityframework.builtin.ability.data.standing;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;

import javax.annotation.Nonnull;

/**
 * A standing row that beats every {@link #intervalTicks()} while nobody is casting (stance upkeep).
 * Not a parked cast, because an entity has one live cast per lane and casts do not persist.
 *
 * <ul>
 * <li>Each beat is a fresh short-lived execution, so it reads live values.</li>
 * <li>Keyed: re-running a {@code Pulse} re-arms its row ({@link #rearm}) rather than adding one.</li>
 * <li>Counted in ticks, not seconds, so upkeep stays tick-exact under lag; saved as seconds to the
 *     next beat, because absolute ticks mean nothing after a relog.</li>
 * </ul>
 */
public final class PulseRow extends StandingRow
{
    public static final PulseRow[] EMPTY_ARRAY = new PulseRow[0];

    public static final BuilderCodec<PulseRow> CODEC = BuilderCodec.builder(PulseRow.class, PulseRow::new, BASE_CODEC)
        .append(new KeyedCodec<>("Interval", Codec.INTEGER), (r, v) -> r.intervalTicks = v != null ? Math.max(1, v) : 1, r -> r.intervalTicks)
        .documentation("Ticks between beats, as installed.").add()
        .append(new KeyedCodec<>("Pending", Codec.FLOAT), (r, v) -> r.pending = v != null ? v : 0f, r -> r.pending)
        .documentation("Seconds to the next beat at the moment of the save.").add()
        .build();

    private int intervalTicks = 1;
    /** Seconds to the next beat as of the last {@link #stampClock}; what is saved and restored. */
    private float pending;

    /** Absolute tick the next beat is due; runtime only. */
    private transient long nextTick;
    /**
     * Whether {@link #nextTick} holds a real deadline. False only for a row just decoded, whose clock
     * is still in {@link #pending} until the first tick converts it.
     */
    private transient boolean clocked;

    private PulseRow() {}

    public PulseRow(@Nonnull String key, @Nonnull String abilityId, @Nonnull String moveName, int intervalTicks,
                    int level, long tick, boolean delayFirst)
    {
        super(key, abilityId, moveName, level);
        rearm(abilityId, moveName, intervalTicks, level, tick, delayFirst);
    }

    /** A row whose clock is still seconds, converted on its first tick; for the pre-StandingWork save shape. */
    public static PulseRow restored(@Nonnull String key, @Nonnull String abilityId, @Nonnull String moveName,
                                    int intervalTicks, int level, float pendingSeconds)
    {
        PulseRow row = new PulseRow();
        row.key = key;
        row.abilityId = abilityId;
        row.moveName = moveName;
        row.intervalTicks = Math.max(1, intervalTicks);
        row.level = Math.max(1, level);
        row.pending = Math.max(0.0f, pendingSeconds);
        return row;
    }

    /**
     * Re-points the row and restarts its clock.
     *
     * @param delayFirst whether the first beat waits a full interval (normally yes, so entry is not
     *                   billed twice)
     */
    public void rearm(@Nonnull String abilityId, @Nonnull String moveName, int intervalTicks, int level,
                      long tick, boolean delayFirst)
    {
        this.abilityId = abilityId;
        this.moveName = moveName;
        this.intervalTicks = Math.max(1, intervalTicks);
        this.level = Math.max(1, level);
        this.nextTick = tick + (delayFirst ? this.intervalTicks : 0L);
        this.clocked = true;
    }

    public int intervalTicks() {
        return this.intervalTicks;
    }

    public long nextTick() {
        return this.nextTick;
    }

    public void setNextTick(long tick) {
        this.nextTick = tick;
    }

    // ======================== THE CLOCK ACROSS A SAVE ========================
    /** Turns restored seconds into a deadline; decode has no world tick. A no-op once clocked. */
    public void restoreClock(long tick, int tps)
    {
        if (this.clocked) return;
        this.clocked = true;
        this.nextTick = tick + Math.max(0L, (long) Math.ceil(this.pending * Math.max(1, tps)));
    }

    /**
     * Re-expresses the deadline as seconds from now. Must be called from the ticking system (the
     * encoder has no world), or every save would reset the upkeep clock.
     */
    public void stampClock(long tick, int tps)
    {
        if (this.clocked) this.pending = Math.max(0.0f, (this.nextTick - tick) / (float) Math.max(1, tps));
    }

    public PulseRow copy()
    {
        PulseRow copy = new PulseRow();
        copy.key = this.key;
        copy.abilityId = this.abilityId;
        copy.moveName = this.moveName;
        copy.level = this.level;
        copy.intervalTicks = this.intervalTicks;
        copy.pending = this.pending;
        copy.nextTick = this.nextTick;
        copy.clocked = this.clocked;
        return copy;
    }
}
