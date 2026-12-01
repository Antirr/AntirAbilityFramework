package me.antir.abilityframework.builtin.ability.builtin.witness.data;

/**
 * How much exposure a witness rule asks for. Only the unit of progress differs; sighting, lapse and
 * payout are shared.
 */
public enum WitnessKind
{
    /** One sighting completes it. */
    GLIMPSE,

    /**
     * N distinct sightings, spaced by {@link WitnessRule#repeatCooldownTicks()}. Progress counts
     * sightings.
     */
    TALLY,

    /**
     * Unbroken exposure for {@link WitnessRule#requiredTicks()}: one tick of progress per tick while
     * the last sighting is fresh. The only kind measured in the tick loop.
     */
    STUDY
}
