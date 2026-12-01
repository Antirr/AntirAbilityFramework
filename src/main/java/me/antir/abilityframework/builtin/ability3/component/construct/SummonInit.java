package me.antir.abilityframework.builtin.ability3.component.construct;

import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.SummonTaming;

/**
 * A JSON-authored initializer applied to a freshly-spawned summon, in the spawn's
 * {@code preAddToWorld} hook (design: decouple per-summon setup from {@link SummonSpawner}).
 * Each init can mutate the baseline {@link SummonTaming} on the {@link SummonContext} or
 * attach further components to the holder — e.g. {@link TamingInit} authors the taming mode.
 * Registered under {@code AbilityRegistries.SUMMON_INITS} ("Type"-dispatched), so new
 * per-summon setup is added by registering an init, never by touching the spawn action.
 */
public interface SummonInit
{
    void initHolder(SummonContext ctx);
}
