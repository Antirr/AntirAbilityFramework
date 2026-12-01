package me.antir.abilityframework.builtin.ability3.core.triggers;

import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;

/**
 * One trigger FAMILY: a type bit paired with the payload its firing systems hand over and
 * the doors that watch it read back. The two facts belong together — a bit is meaningless
 * without knowing what fires with it, and a payload type is meaningless without knowing
 * which door it reaches — so they are declared once, here, instead of a constant in one
 * file and a {@code payloadType()} override in another.
 *
 * <p>This is what makes the fire path type-safe: {@code AbilityActivator.fireTrigger} and
 * {@code TriggerDispatch.dispatch} take a {@code TriggerFamily<P>} and a {@code P}, so
 * handing {@link #ON_VOLUME} a {@link Damage} is a compile error rather than a door that
 * silently never opens. It cannot separate two families that carry the SAME payload (the
 * four damage families below), which is why {@link EventTrigger#matchesPayload} still
 * reports a mismatch at runtime.
 *
 * <p>Bits are compile-time only (masks are transient, never persisted), so claim order
 * across restarts doesn't matter — the only rule is claim-before-first-compile, which
 * holding a family in a {@code static final} field on the trigger class guarantees. 32 bits
 * exist in total; the core families below take the first 16 and the rest are available to
 * ALL downstream projects combined. A pure {@link Trigger.Binding} kind never claims one.
 *
 * @param <P> the payload this family carries; {@link Void} when the bit alone is the event
 */
public final class TriggerFamily<P>
{
    // ======================== ALLOCATION STATE ========================
    // Declared BEFORE the families below, and it has to stay that way: static fields
    // initialize in textual order, so a family claimed above this line would read nextBit
    // as 0 (the int default) and every family would collapse onto the same dead bit.
    private static int nextBit = 1;
    private static final java.util.List<String> CLAIMANTS = new java.util.ArrayList<>(32);

    // ======================== CORE FAMILIES ========================
    /** The owner took damage; the attacker (when known) seeds the target buffer. */
    public static final TriggerFamily<Damage> ON_DAMAGE_TAKEN = claim("OnDamageTaken", Damage.class);
    /** The owner dealt damage; the victim seeds the target buffer. */
    public static final TriggerFamily<Damage> ON_DEALT_DAMAGE = claim("OnDealtDamage", Damage.class);
    /** The owner's damage killed its victim. */
    public static final TriggerFamily<Damage> ON_KILL = claim("OnKill", Damage.class);
    /** The owner died, any cause; the payload is the killing blow. */
    public static final TriggerFamily<Damage> ON_DEATH = claim("OnDeath", Damage.class);
    /** Another of the owner's abilities was cast. */
    public static final TriggerFamily<AbilityProgram> ON_CAST_OTHER = claim("OnCastOther", AbilityProgram.class);
    /** An AntirAttributes effective value changed on the owner. */
    public static final TriggerFamily<AttributeChange> ON_ATTRIBUTE_CHANGED = claim("OnAttributeChanged", AttributeChange.class);
    /** An AntirAttributes value CROSSED a line (the same change payload, read as an edge). */
    public static final TriggerFamily<AttributeChange> ON_ATTRIBUTE_THRESHOLD = claim("OnAttributeThreshold", AttributeChange.class);
    /** The owner entered or left an engine trigger volume. */
    public static final TriggerFamily<OnVolumeTrigger.Volume> ON_VOLUME = claim("OnVolume", OnVolumeTrigger.Volume.class);
    /** The owner received an ability signal (the listening half of FireSignal). */
    public static final TriggerFamily<OnSignalTrigger.Signal> ON_SIGNAL = claim("OnSignal", OnSignalTrigger.Signal.class);

    /**
     * Polled, not fired: {@code TriggerSystems.StatThreshold} walks these doors with its own
     * stateful matcher and reads the live stat map, so nothing is ever handed over.
     */
    public static final TriggerFamily<Void> ON_STAT_THRESHOLD = claim("OnStatThreshold", Void.class);
    /** Paced per-slot by {@code AbilitySystems.IntervalTriggerSystem}; keeps a bit only for the mask fast-reject. */
    public static final TriggerFamily<Void> ON_TICK_INTERVAL = claim("OnTickInterval", Void.class);
    /** Driven by {@code MovementStateSystem}'s own matchers, which read the door's set/edge fields directly. */
    public static final TriggerFamily<Void> ON_MOVEMENT_STATE = claim("OnMovementState", Void.class);
    /** The ability gained a level; the slot IS the dispatch's slot filter. */
    public static final TriggerFamily<Void> ON_LEVEL_UP = claim("OnLevelUp", Void.class);
    /** The ability became the active bar's selection. */
    public static final TriggerFamily<Void> ON_SELECT = claim("OnSelect", Void.class);
    /** The ability stopped being the active bar's selection. */
    public static final TriggerFamily<Void> ON_DESELECT = claim("OnDeselect", Void.class);
    /** The ability left the loadout entirely. */
    public static final TriggerFamily<Void> ON_UNSLOTTED = claim("OnUnslotted", Void.class);

    private final int bit;
    private final Class<P> payloadType;
    private final String name;

    private TriggerFamily(int bit, Class<P> payloadType, String name)
    {
        this.bit = bit;
        this.payloadType = payloadType;
        this.name = name;
    }

    /**
     * Claims the next free type bit for a family carrying {@code payloadType} ({@code
     * Void.class} when the bit alone is the whole event). Called once per trigger type, from
     * a {@code static final} field on the trigger class so the bit exists before any program
     * compiles. {@code name} is what an exhaustion error names, so make it the door's
     * authored type ("OnVolume", "JJH:OnDamageStopped").
     */
    public static synchronized <P> TriggerFamily<P> claim(String name, Class<P> payloadType)
    {
        int bit = nextBit;
        // Zero means one of two things, and both are fatal rather than silent: 32 bits are gone,
        // or a family was declared ABOVE the allocation state and read nextBit at its int default
        // (see the note there) — in which case every family after it would share a dead bit and
        // no door would ever open.
        if (bit == 0)
            throw new IllegalStateException("trigger family \"" + name + "\" got no bit: either all 32 are claimed "
                + "(claimants: " + CLAIMANTS + "), or a family is declared above TriggerFamily's allocation state");
        if (payloadType == null)
            throw new IllegalArgumentException("trigger family \"" + name + "\" needs a payload type (Void.class if it carries none)");
        nextBit <<= 1;
        CLAIMANTS.add(name != null ? name : "unnamed");
        return new TriggerFamily<>(bit, payloadType, name != null ? name : "unnamed");
    }

    /** This family's type bit, for the per-entity and per-program mask fast-rejects. */
    public int bit() {
        return bit;
    }

    /** The payload this family carries; {@code Void.class} for a payload-less family. */
    public Class<P> payloadType() {
        return payloadType;
    }

    /** The authored type name, for diagnostics. */
    public String name() {
        return name;
    }

    @Override
    public String toString() {
        return name;
    }
}
