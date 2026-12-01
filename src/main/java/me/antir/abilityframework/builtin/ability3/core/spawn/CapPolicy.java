package me.antir.abilityframework.builtin.ability3.core.spawn;

import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.SummonTracker;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * What happens when a spawn would push a Group past its cap (design doc 8.9). Registered
 * by name in {@link SpawnStrategies#CAP_POLICIES} and referenced from JSON as a bare
 * string ({@code "CapPolicy": "ReplaceOldest"}).
 */
public interface CapPolicy
{
    /**
     * Resolve an overflow of {@code overflow} living members before spawning: trim the
     * request, evict old members, or both. Returns how many may actually spawn
     * (&le; 0 aborts the spawn).
     */
    int resolveOverflow(AbilityContext ctx, SummonTracker tracker, String group, int spawnCount, int overflow);
}
