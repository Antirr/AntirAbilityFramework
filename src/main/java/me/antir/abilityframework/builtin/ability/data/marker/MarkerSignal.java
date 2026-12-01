package me.antir.abilityframework.builtin.ability.data.marker;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.data.Names;
import me.antir.abilityframework.data.combat.CastProvenance;
import me.antir.abilityframework.data.combat.DamageChannel;

import javax.annotation.Nullable;

/**
 * Something that happened to an entity, as a marker reaction reads it: a name and up to
 * {@link #CHANNELS} numbers. Hosts can raise their own by name alone.
 *
 * <ul>
 * <li>Names are interned once and never renumbered (not cleared on reload): an id below
 *     {@link #MASK_WIDTH} is a bit in live components' {@code signalMask}. Higher ids cost a scan.</li>
 * <li>Channels are one global name table, so {@code $Signal.Amount} means the same everywhere. A
 *     channel a signal does not set reads 0.</li>
 * </ul>
 */
public final class MarkerSignal
{
    /**
     * How many numbers one signal may carry. Over the cap {@link #channel} returns -1 and
     * {@code $Signal.<Name>} fails to link; framework plus host already use about nine.
     */
    public static final int CHANNELS = 16;

    public static final int MASK_WIDTH = 64;

    /** Signal names. Never {@link Names#clear() cleared}. */
    public static final Names NAMES = new Names("marker signal", 1 << 12);

    /** Channel names, likewise permanent: indices are baked into compiled {@code $Signal.X}. */
    public static final Names CHANNEL_NAMES = new Names("signal channel", CHANNELS);

    // ======================== THE ONES THE FRAMEWORK RAISES ========================
    /** The carrier was hurt. {@code Target} is whoever hurt them. */
    public static final int DAMAGED = intern("Damaged");
    /** The carrier hurt somebody. {@code Target} is the victim. */
    public static final int DEALT = intern("Dealt");
    /** The carrier died. {@code Target} is whoever killed them, when there was one. */
    public static final int DIED = intern("Died");
    /** The carrier killed somebody. {@code Target} is the victim. */
    public static final int KILLED = intern("Killed");
    /** The carrier came into an area. {@code Target} is whatever carries the area. */
    public static final int ENTERED = intern("Entered");
    /** The carrier went out of an area, or the area went away under them. {@code Target} is its carrier. */
    public static final int LEFT = intern("Left");

    /**
     * The mark itself is over: expired, unmarked, last use spent, or cleared by a death. The teardown
     * seam; carries no channels and no other side (the row is already gone).
     */
    public static final int ENDED = intern("Ended");

    /**
     * The carrier's {@code Guard} answered a blow. {@code Target} is whoever swung. {@link #AMOUNT} is
     * what got through (writable, changes the hit), {@link #REMOVED} what the guard took off.
     */
    public static final int BLOCKED = intern("Blocked");

    /**
     * The carrier could not pay the guard's per-hit upkeep: the blow landed unreduced and the guard
     * came off. Raised instead of {@link #BLOCKED}, never with it. {@link #AMOUNT} is the whole hit.
     */
    public static final int GUARD_BROKEN = intern("GuardBroken");

    /**
     * The carrier's {@code Parry} deflected a blow entirely. {@code Target} is whoever swung.
     * {@link #AMOUNT} and {@link #REMOVED} are both the blow's worth; writing {@link #AMOUNT} back does
     * not restore the hit. {@link #TIMING} grades the read.
     */
    public static final int PARRIED = intern("Parried");

    /**
     * A {@link me.antir.abilityframework.builtin.ability.components.markers.combat.Perilous} blow came
     * through the carrier's defence. {@code Target} is whoever swung; {@link #AMOUNT} is what landed,
     * {@link #REMOVED} what the defence still took off. Never also {@link #BLOCKED}.
     */
    public static final int PIERCED = intern("Pierced");

    // ======================== THE CHANNELS THOSE FILL ========================
    /** Damage before the reaction touches it. Writing it back changes the hit. */
    public static final int AMOUNT = channel("Amount");
    /** The engine {@code DamageCause} index. */
    public static final int CAUSE = channel("Cause");
    /** Degrees between the carrier's facing and the direction the hit came from; 0 = dead ahead. */
    public static final int ANGLE = channel("Angle");
    /** 1 when the hit arrived on a projectile. */
    public static final int PROJECTILE = channel("Projectile");

    // ======================== WHERE A HIT CAME FROM ========================
    /**
     * {@code SRC_*}: independent bits for what is behind a signal, read by {@code Source.<Kind>}. A
     * field rather than a channel; a hit is often several at once (an ability's arrow).
     */
    public static final int SRC_NONE = 0;
    public static final int SRC_ENTITY = 1;
    /** The source is still the shooter. */
    public static final int SRC_PROJECTILE = 1 << 1;
    /** A {@code CastProvenance} is attached. */
    public static final int SRC_ABILITY = 1 << 2;
    /** An entity source with no ability behind it. */
    public static final int SRC_INTERACTION = 1 << 3;
    /** A fall, drowning, lava. */
    public static final int SRC_ENVIRONMENT = 1 << 4;
    /** Nothing should be able to ward this. */
    public static final int SRC_COMMAND = 1 << 5;
    /** How much a defence took off the hit, on {@link #BLOCKED}/{@link #PARRIED}/{@link #PIERCED}. */
    public static final int REMOVED = channel("Removed");

    /**
     * How clean a {@link #PARRIED} read was: 1 on the window's opening frame, falling linearly to 0.
     * A fraction so reactions survive the window scaling. Zero on every other signal.
     */
    public static final int TIMING = channel("Timing");

    private MarkerSignal() {}

    /** The id for a signal name, minting one on first sight. */
    public static int intern(String name) {
        return NAMES.intern(name);
    }

    /** The id for a name that has already been seen, or {@link Names#UNKNOWN}. */
    public static int idOf(@Nullable String name) {
        return NAMES.indexOf(name);
    }

    @Nullable
    public static String nameOf(int id) {
        return NAMES.name(id);
    }

    /** The channel index for a name, minting one on first sight; -1 when the table is full. */
    public static int channel(String name)
    {
        int existing = CHANNEL_NAMES.indexOf(name);
        if (existing != Names.UNKNOWN) return existing;
        if (CHANNEL_NAMES.size() >= CHANNELS) return -1;
        return CHANNEL_NAMES.intern(name);
    }

    /** The mask bit for a signal id, or 0 for one past the fast tier. */
    public static long bit(int signalId) {
        return signalId >= 0 && signalId < MASK_WIDTH ? 1L << signalId : 0L;
    }

    /**
     * One signal in flight. The raiser fills it, every matching reaction reads and may write it, and
     * the raiser reads {@link #AMOUNT} and {@link #cancelled} back onto the engine event. Never hold
     * one past the dispatch: it is reused across carriers and {@link #other} is a live ref.
     */
    public static final class Signal
    {
        public int id;

        /** The other side: the attacker for {@code Damaged}, the victim for {@code Dealt}. */
        @Nullable
        public Ref<EntityStore> other;

        /** Indexed by {@link #channel}; read as {@code $Signal.Name}. */
        public final float[] channels = new float[CHANNELS];

        /** False for signals about something already over, so a {@code Cancel} there is diagnosable. */
        public boolean cancellable;

        /** Set by the {@code Cancel} verb. */
        public boolean cancelled;

        /** The hit's own provenance (not a copy). Read by {@code From.<tag>} and {@code From.Ability.<Id>}. */
        @Nullable
        public CastProvenance provenance;

        /** {@code SRC_*} bits. Read by {@code Source.<Kind>}. */
        public int sourceKind;

        /** How the hit was delivered, as a {@code DamageChannel} index. Read by {@code Channel.<Id>}. */
        public int channel = DamageChannel.ABSENT;

        public Signal reset(int id, @Nullable Ref<EntityStore> other, boolean cancellable)
        {
            this.id = id;
            this.other = other;
            this.cancellable = cancellable;
            this.cancelled = false;
            this.provenance = null;
            this.sourceKind = SRC_NONE;
            this.channel = DamageChannel.ABSENT;
            java.util.Arrays.fill(this.channels, 0.0f);
            return this;
        }

        /** Reads a channel; -1 (an unregistered name) reads 0. */
        public float get(int channel) {
            return channel >= 0 && channel < CHANNELS ? this.channels[channel] : 0.0f;
        }

        public void set(int channel, float value)
        {
            if (channel >= 0 && channel < CHANNELS) this.channels[channel] = value;
        }
    }
}
