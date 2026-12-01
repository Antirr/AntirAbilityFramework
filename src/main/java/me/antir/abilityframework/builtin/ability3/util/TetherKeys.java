package me.antir.abilityframework.builtin.ability3.util;

/**
 * The {@code AbilityData} keys a Tether construct reads and reports on. They are the whole control
 * surface between an ability program and its rope: the behavior owns how a rope looks and unravels,
 * the program owns when it tightens, reels and ends, and these spellings are how the two talk.
 *
 * <p>Content API — an authored ability writes and reads them by name, so renaming one breaks
 * assets, not just code.
 */
public final class TetherKeys
{
    private TetherKeys() {}

    /**
     * How taut the rope is drawn, 0 (fully slack, maximum droop) to 1 (dead straight). Written by
     * the ability as the grapple takes the strain.
     */
    public static final String TENSION = "Tether.Tension";

    /**
     * Reel the rope in: {@code 1} from the HAND end (the hook stays where it struck), {@code 2} from
     * the ANCHOR end (the hook comes back). {@code 0} or absent draws normally.
     */
    public static final String RETRACT = "Tether.Retract";

    /**
     * Raised by the behavior when the last segment is gone. The ability's cue to despawn the tether
     * construct — the behavior never removes its own construct, because only the program knows
     * whether the grapple as a whole is over.
     */
    public static final String DONE = "Tether.Done";

    /**
     * Raised by the behavior when a segment was destroyed and the rope has been severed. The
     * ability's cue to drop whatever the rope was holding up.
     */
    public static final String BROKEN = "Tether.Broken";
}
