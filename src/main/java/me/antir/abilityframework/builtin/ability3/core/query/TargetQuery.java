package me.antir.abilityframework.builtin.ability3.core.query;

import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Populates the context's pooled target buffer (design doc 9). One query gathers,
 * multiple actions consume.
 */
public interface TargetQuery
{
    void gather(AbilityContext ctx);

    default void link(LinkContext ctx) {}
}
