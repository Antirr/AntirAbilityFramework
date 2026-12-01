package me.antir.abilityframework.builtin.ability3.core.spawn;

/**
 * The shared authored geometry a spawn action hands its {@link PlacementStrategy}: the
 * built-in placements read these instead of carrying their own copies of the action's
 * Range/PierceBlocks/SpawnDistance keys, so the JSON surface stays flat and unchanged.
 * Custom placements are free to ignore it.
 */
public final class SpawnGeometry
{
    /** Max distance for ray/look placements (SpawnConstruct's {@code Range}). */
    public final float range;
    /** Solid blocks a look-ray may pass through (resolved {@code PierceBlocks}). */
    public final int pierceBudget;
    /** Blocks in front of the caster for offset placements (SummonNpc's {@code SpawnDistance}); 0 = at the feet. */
    public final float forwardDistance;

    public SpawnGeometry(float range, int pierceBudget, float forwardDistance)
    {
        this.range = range;
        this.pierceBudget = pierceBudget;
        this.forwardDistance = forwardDistance;
    }
}
