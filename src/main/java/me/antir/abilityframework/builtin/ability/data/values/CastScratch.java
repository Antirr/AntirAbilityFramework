package me.antir.abilityframework.builtin.ability.data.values;

import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.components.ValueOverridesComponent;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;

import javax.annotation.Nullable;

/**
 * Resolves a program's {@link Stage#CAST} values once per tick, so per-victim reads are array indexes
 * instead of formula re-evaluations.
 *
 * <ul>
 * <li>Staleness is stamped: a grant or revoke moves {@link ValueOverridesComponent#version}, and the
 *     scratch remembers the version and tick it was filled at.</li>
 * <li>The array is sized once at activation and never resized, so an {@link AbilityContext} can alias
 *     it.</li>
 * </ul>
 */
public final class CastScratch
{
    private static final float[] EMPTY = new float[0];

    private CastScratch() {}

    /** Sizes a scratch array for a program. Activation only. */
    public static float[] allocate(int castValueCount) {
        return castValueCount <= 0 ? EMPTY : new float[castValueCount];
    }

    /** Resolves every CAST-stage value (in scratch-slot order) and stamps the tick and version. */
    public static void fill(AbilityContext ctx, @Nullable Value[] castValues, long tick)
    {
        AbilityCast cast = ctx.cast();
        cast.scratchTick = tick;
        cast.scratchVersion = versionOf(ctx);
        if (castValues == null || castValues.length == 0) return;

        float[] scratch = ctx.scratch;
        int count = Math.min(scratch.length, castValues.length);
        for (int i = 0; i < count; i++)
        {
            Value value = castValues[i];
            scratch[i] = value != null ? value.resolveNow(ctx, null) : 0.0f;
        }
    }

    /**
     * Re-fills when the override version moved or the tick advanced. The per-tick refill matters:
     * CAST values read live state (stats, pools) that moves during a long channel.
     */
    public static void refreshIfStale(AbilityContext ctx, @Nullable Value[] castValues, long tick)
    {
        AbilityCast cast = ctx.cast();
        if (cast.scratchTick == tick && cast.scratchVersion == versionOf(ctx)) return;
        fill(ctx, castValues, tick);
    }

    private static int versionOf(AbilityContext ctx)
    {
        ValueOverridesComponent overrides = ctx.getValueOverrides();
        return overrides != null ? overrides.version : 0;
    }
}
