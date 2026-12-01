package me.antir.abilityframework.builtin.ability.components.runtime.cast;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * The gate's last answer for each castable thing on this entity, filled by a sweep that has a
 * {@code CommandBuffer}, so readouts without one (loadout repaint, radial refresher) never probe.
 *
 * <ul>
 * <li>Three states: {@link #UNKNOWN} (not answered yet) must be drawn as last drawn, never as castable.</li>
 * <li>Slots are probed by slot (full learned gate); watched abilities by name, which marks the request
 *     FIXED and skips the learned gate. A readout reads whichever matches the click it draws.</li>
 * <li>Not persisted.</li>
 * </ul>
 */
public final class CastableViewComponent implements Component<EntityStore>
{
    /** Not answered yet: draw whatever was drawn last. */
    public static final int UNKNOWN = 0;
    /** The gate said yes as of {@link #sweptTick()}. */
    public static final int READY = 1;
    /** The gate said no; see {@link #slotReason(int)}. */
    public static final int LOCKED = 2;

    /** Ticks a watched ability survives without being asked about (wheels only ask while open). */
    private static final long WATCH_TTL_TICKS = 200L;

    private static final int[] NO_STATES = new int[0];
    private static final String[] NO_REASONS = new String[0];
    private static final long[] NO_LONGS = new long[0];

    // ======================== SLOTS ========================
    private int[] slotStates = NO_STATES;
    private String[] slotReasons = NO_REASONS;
    private long[] slotRemaining = NO_LONGS;

    /** When the slot half was last filled. */
    private long sweptTick = Long.MIN_VALUE;

    // ======================== WATCHED ABILITIES ========================
    private String[] watchIds = NO_REASONS;
    private int[] watchStates = NO_STATES;
    private String[] watchReasons = NO_REASONS;
    private long[] watchAsked = NO_LONGS;

    /**
     * Volatile because a wheel may read off the world thread. Writers fill every array slot before
     * publishing the count, so a reader never sees a counted entry that is not yet written.
     */
    private volatile int watchCount;

    public static ComponentType<EntityStore, CastableViewComponent> getComponentType() {
        return AbilityModule.get().getCastableViewComponentType();
    }

    // ======================== READING ========================
    /** Out of range (a bar grown since the sweep) answers {@link #UNKNOWN}. */
    public int slotState(int slot) {
        return slot >= 0 && slot < this.slotStates.length ? this.slotStates[slot] : UNKNOWN;
    }

    @Nullable
    public String slotReason(int slot) {
        return slot >= 0 && slot < this.slotReasons.length ? this.slotReasons[slot] : null;
    }

    /** Ticks until a slot's refusal lapses, or 0 when waiting would not fix it. */
    public long slotRemaining(int slot) {
        return slot >= 0 && slot < this.slotRemaining.length ? this.slotRemaining[slot] : 0L;
    }

    public long sweptTick() {
        return this.sweptTick;
    }

    /**
     * The last answer for an ability by name, registering a watch so the next sweep answers it (the
     * first ask returns {@link #UNKNOWN}).
     *
     * @param tick keeps the watch alive
     */
    public int abilityState(String abilityId, long tick)
    {
        if (abilityId == null || abilityId.isEmpty()) return UNKNOWN;

        int count = this.watchCount;
        String[] ids = this.watchIds;
        // Read once and bounded by both: growth swaps the array reference, so this pair stays consistent.
        for (int i = 0; i < count && i < ids.length; i++)
        {
            if (ids[i] == null || !ids[i].equals(abilityId)) continue;
            this.watchAsked[i] = tick;
            return this.watchStates[i];
        }

        watch(abilityId, tick);
        return UNKNOWN;
    }

    private void watch(String abilityId, long tick)
    {
        int at = this.watchCount;
        if (at == this.watchIds.length)
        {
            int capacity = at == 0 ? 8 : at * 2;
            this.watchIds = Arrays.copyOf(this.watchIds, capacity);
            this.watchStates = Arrays.copyOf(this.watchStates, capacity);
            this.watchReasons = Arrays.copyOf(this.watchReasons, capacity);
            this.watchAsked = Arrays.copyOf(this.watchAsked, capacity);
        }
        this.watchIds[at] = abilityId;
        this.watchStates[at] = UNKNOWN;
        this.watchReasons[at] = null;
        this.watchAsked[at] = tick;
        // Published last; see the field note.
        this.watchCount = at + 1;
    }

    // ======================== WRITING (the sweep's half) ========================
    /** Sizes the slot half to the bar being swept, keeping answers that still line up. */
    public void beginSweep(int slots, long tick)
    {
        if (this.slotStates.length != slots)
        {
            this.slotStates = Arrays.copyOf(this.slotStates, slots);
            this.slotReasons = Arrays.copyOf(this.slotReasons, slots);
            this.slotRemaining = Arrays.copyOf(this.slotRemaining, slots);
        }
        this.sweptTick = tick;
    }

    public void setSlot(int slot, boolean castable, @Nullable String reason, long remaining)
    {
        if (slot < 0 || slot >= this.slotStates.length) return;
        this.slotStates[slot] = castable ? READY : LOCKED;
        this.slotReasons[slot] = castable ? null : reason;
        this.slotRemaining[slot] = castable ? 0L : remaining;
    }

    /** An empty slot reads as ready, not locked. */
    public void clearSlot(int slot)
    {
        if (slot < 0 || slot >= this.slotStates.length) return;
        this.slotStates[slot] = READY;
        this.slotReasons[slot] = null;
        this.slotRemaining[slot] = 0L;
    }

    public int watchCount() {
        return this.watchCount;
    }

    public String watchId(int index) {
        return this.watchIds[index];
    }

    public void setWatch(int index, boolean castable, @Nullable String reason)
    {
        if (index < 0 || index >= this.watchCount) return;
        this.watchStates[index] = castable ? READY : LOCKED;
        this.watchReasons[index] = castable ? null : reason;
    }

    /** Drops watches not asked about within the TTL. Backwards because of swap-remove. */
    public void expireWatches(long tick)
    {
        int count = this.watchCount;
        for (int i = count - 1; i >= 0; i--)
        {
            if (tick - this.watchAsked[i] < WATCH_TTL_TICKS) continue;

            int last = --count;
            this.watchIds[i] = this.watchIds[last];
            this.watchStates[i] = this.watchStates[last];
            this.watchReasons[i] = this.watchReasons[last];
            this.watchAsked[i] = this.watchAsked[last];
        }
        // Published once, after every move.
        this.watchCount = count;
    }

    @Override
    public Component<EntityStore> clone()
    {
        CastableViewComponent copy = new CastableViewComponent();
        copy.slotStates = this.slotStates.clone();
        copy.slotReasons = this.slotReasons.clone();
        copy.slotRemaining = this.slotRemaining.clone();
        copy.sweptTick = this.sweptTick;
        copy.watchIds = this.watchIds.clone();
        copy.watchStates = this.watchStates.clone();
        copy.watchReasons = this.watchReasons.clone();
        copy.watchAsked = this.watchAsked.clone();
        copy.watchCount = this.watchCount;
        return copy;
    }
}
