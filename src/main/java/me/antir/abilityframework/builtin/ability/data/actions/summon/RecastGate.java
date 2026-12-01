package me.antir.abilityframework.builtin.ability.data.actions.summon;

import me.antir.abilityframework.builtin.ability.components.AbilityCooldownsComponent;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.resource.CooldownCost;
import me.antir.abilityframework.builtin.ability.data.actions.resource.ICost;

/**
 * A cost that refuses a summoning while its recast runs, and never arms anything. The lockout is
 * armed by {@code SummonTamingSystems.Sweep} when the summon ends; a {@link CooldownCost} would arm
 * it when the calling cast ends.
 *
 * <ul>
 * <li>A cost rather than a {@code Require} so {@code CastGateSystems} refuses before the press (tile
 *     greyed, crosshair line). {@code GateCost} is the expression-based sibling.</li>
 * <li>Uses the ability's own cooldown row, which {@code CooldownView.of} already reads for every
 *     tile.</li>
 * </ul>
 */
public final class RecastGate implements ICost
{
    private final int keyId;
    private final String describe;

    public RecastGate(int keyId, String abilityId)
    {
        this.keyId = keyId;
        this.describe = "recast " + abilityId;
    }

    @Override
    public boolean check(AbilityContext ctx)
    {
        AbilityCooldownsComponent cooldowns = ctx.cooldowns();
        if (cooldowns == null || cooldowns.ready(this.keyId, ctx.tick(), ctx.tps())) return true;

        ctx.blocked = this.describe;
        return false;
    }

    /** Nothing: the row is armed when the summon ends. */
    @Override
    public void pay(AbilityContext ctx) {}

    @Override
    public String describe() {
        return this.describe;
    }

    /** So the calling move greys and sweeps like any other cooldown. */
    @Override
    public int cooldownKey() {
        return this.keyId;
    }
}
