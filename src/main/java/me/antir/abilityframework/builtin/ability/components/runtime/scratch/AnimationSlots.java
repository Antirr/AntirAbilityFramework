package me.antir.abilityframework.builtin.ability.components.runtime.scratch;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.AnimationSlot;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * What the framework holds in each of one entity's animation slots and what is still owed them
 * (clip, due tick, stage), as parallel per-slot arrays. The newest play overwrites a slot's row,
 * which is the ownership rule.
 *
 * <ul>
 * <li>Attached once and never detached: attach/remove moves archetype chunks, and the idle cost is
 *     one compare against {@link #nextDue}.</li>
 * <li>Never persisted; in particular {@link #warm} describes a client session.</li>
 * </ul>
 */
public final class AnimationSlots implements Component<EntityStore>
{
    /** Nothing is due on this slot. */
    public static final byte IDLE = 0;
    /** A deferred first play: the real clip goes out on {@link #dueTick}, after the warm-up. */
    public static final byte PLAY = 1;
    /** The clip has run its length: blend out (or, off the Action slot, stop outright). */
    public static final byte BLEND = 2;
    /** The blend-out has shown long enough: empty the slot. */
    public static final byte RELEASE = 3;

    /**
     * Warms a cold first-person overlay and is blended through on the way to an empty slot; every
     * animation set inherits it.
     */
    public static final String NEUTRAL = "Idle";

    private static final int SLOTS = AnimationSlot.VALUES.length;
    private static final long NEVER = Long.MAX_VALUE;

    /**
     * The clip each slot shows or is about to; null where not held. Also the repeat test: the client
     * ignores a replay of the clip already in the slot, so a match stops the slot first.
     */
    private final String[] clip = new String[SLOTS];
    private final String[] set = new String[SLOTS];
    private final boolean[] self = new boolean[SLOTS];

    private final byte[] stage = new byte[SLOTS];
    private final long[] dueTick = new long[SLOTS];
    /** Ticks from a {@link #PLAY} to the clear it owes; 0 when the clip is meant to hold its pose. */
    private final int[] clearTicks = new int[SLOTS];

    /**
     * Whether the first-person {@code Action} overlay has been woken this session. A cold overlay has
     * nothing to blend from, so the first swing would never end. Players only.
     */
    private boolean warm;

    /** Earliest {@link #dueTick} across slots; recomputed on write so the per-tick read is one compare. */
    private long nextDue = NEVER;

    public AnimationSlots()
    {
        Arrays.fill(this.dueTick, NEVER);
    }

    @Nullable
    public static ComponentType<EntityStore, AnimationSlots> getComponentType()
    {
        AbilityModule module = AbilityModule.get();
        return module != null ? module.getAnimationSlotsComponentType() : null;
    }

    // ======================== WARM-UP ========================
    public boolean isWarm() {
        return this.warm;
    }

    public void setWarm(boolean warm) {
        this.warm = warm;
    }

    // ======================== ROWS ========================
    @Nullable
    public String clipOn(AnimationSlot slot) {
        return this.clip[slot.ordinal()];
    }

    public byte stageOn(AnimationSlot slot) {
        return this.stage[slot.ordinal()];
    }

    public long dueTickOn(AnimationSlot slot) {
        return this.dueTick[slot.ordinal()];
    }

    @Nullable
    public String setOn(AnimationSlot slot) {
        return this.set[slot.ordinal()];
    }

    public boolean selfOn(AnimationSlot slot) {
        return this.self[slot.ordinal()];
    }

    public int clearTicksOn(AnimationSlot slot) {
        return this.clearTicks[slot.ordinal()];
    }

    /**
     * Records a clip on a slot and what is owed it next. Unconditional: the newest play owns the slot,
     * so a clear owed by an earlier swing cannot fire.
     *
     * @param stage      {@link #IDLE} when the clip is meant to hold its final pose
     * @param dueTick    when {@code stage} comes due; ignored for {@link #IDLE}
     * @param clearTicks ticks from a deferred {@link #PLAY} to the clear it owes, else 0
     */
    public void hold(AnimationSlot slot, @Nullable String clip, @Nullable String set, boolean self, byte stage, long dueTick, int clearTicks)
    {
        int i = slot.ordinal();
        this.clip[i] = clip;
        this.set[i] = set;
        this.self[i] = self;
        this.stage[i] = stage;
        this.dueTick[i] = stage == IDLE ? NEVER : dueTick;
        this.clearTicks[i] = clearTicks;
        recomputeNextDue();
    }

    /** Moves a slot to its next stage without touching what it is showing. */
    public void advance(AnimationSlot slot, byte stage, long dueTick)
    {
        int i = slot.ordinal();
        this.stage[i] = stage;
        this.dueTick[i] = stage == IDLE ? NEVER : dueTick;
        recomputeNextDue();
    }

    public void clear(AnimationSlot slot) {
        hold(slot, null, null, false, IDLE, NEVER, 0);
    }

    /** {@link Long#MAX_VALUE} when nothing is due. */
    public long nextDue() {
        return this.nextDue;
    }

    private void recomputeNextDue()
    {
        long earliest = NEVER;
        for (int i = 0; i < SLOTS; i++)
        {
            if (this.dueTick[i] < earliest) earliest = this.dueTick[i];
        }
        this.nextDue = earliest;
    }

    @Override
    public Component<EntityStore> clone()
    {
        AnimationSlots copy = new AnimationSlots();
        System.arraycopy(this.clip, 0, copy.clip, 0, SLOTS);
        System.arraycopy(this.set, 0, copy.set, 0, SLOTS);
        System.arraycopy(this.self, 0, copy.self, 0, SLOTS);
        System.arraycopy(this.stage, 0, copy.stage, 0, SLOTS);
        System.arraycopy(this.dueTick, 0, copy.dueTick, 0, SLOTS);
        System.arraycopy(this.clearTicks, 0, copy.clearTicks, 0, SLOTS);
        copy.warm = this.warm;
        copy.nextDue = this.nextDue;
        return copy;
    }
}
