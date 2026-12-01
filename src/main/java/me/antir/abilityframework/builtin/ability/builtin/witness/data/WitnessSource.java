package me.antir.abilityframework.builtin.ability.builtin.witness.data;

/**
 * How a sighting reached the observer. A rule accepts a bitmask of these ({@link WitnessRule#sources()}).
 */
public enum WitnessSource
{
    /** Damage from the ability, reported by the host's damage path (per tick for a DoT). */
    DAMAGE,

    /** An effect, force or stat change from the ability, reported by the action that lands it. */
    EFFECT,

    /** Carrying a component, reported every tick by a feed ({@link WitnessRule#whileCarrying}). */
    PRESENCE;

    public static final int ANY = (1 << values().length) - 1;

    public int bit() {
        return 1 << ordinal();
    }

    public static int mask(WitnessSource... sources)
    {
        int bits = 0;
        if (sources == null) return bits;
        for (WitnessSource source : sources)
        {
            if (source != null) bits |= source.bit();
        }
        return bits;
    }
}
