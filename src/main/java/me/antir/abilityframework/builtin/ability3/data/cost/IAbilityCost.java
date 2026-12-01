package me.antir.abilityframework.builtin.ability3.data.cost;

import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/** A spendable cast cost. Affordability is checked for all costs before any is spent. */
public interface IAbilityCost
{
    boolean canAfford(AbilityContext ctx);

    void spend(AbilityContext ctx);

    /**
     * The post-modifier amount this cost would deduct right now — the SAME value
     * {@link #canAfford} and {@link #spend} use internally, so a UI preview and the
     * actual spend can never diverge. Returns 0 when the cost is not a simple scalar.
     */
    default float effectiveAmount(AbilityContext ctx) {
        return 0.0f;
    }

    default void link(LinkContext ctx) {
    }
}
