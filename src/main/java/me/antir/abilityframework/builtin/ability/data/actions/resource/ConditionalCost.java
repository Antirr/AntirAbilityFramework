package me.antir.abilityframework.builtin.ability.data.actions.resource;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.values.Predicate;

import java.util.function.IntConsumer;

/**
 * A cost that only applies while {@code "When"} holds, on any row of a {@code Resources} block.
 *
 * <pre>
 * "Resources": {
 *   "Stat": [
 *     { "Stat": "Stamina",      "Amount": "@Cost * 2", "When": "Trait.Heavenly_Restriction_Physical" },
 *     { "Stat": "CursedEnergy", "Amount": "@Surcharge", "When": "!Trait.Heavenly_Restriction_Physical" }
 *   ]
 * }
 * </pre>
 *
 * <ul>
 * <li>Use this rather than splitting a {@code Resources} block across an {@code If}: a block in a
 *     branch arm is off the certain path, is never hoisted to the gate, and can leave half a price
 *     paid. The wrapper stays in one hoisted block, checked atomically at the press.</li>
 * <li>The condition is evaluated separately in {@link #check} and {@link #pay}, so it must not read
 *     anything the block spends. Meant for facts about the caster (trait, race, stance).</li>
 * <li>{@code When}, not {@code If}: {@link GateCost} already reads {@code If} in its own body.</li>
 * </ul>
 */
public final class ConditionalCost implements ICost
{
    private final ICost inner;
    private final Predicate when;

    public ConditionalCost(ICost inner, Predicate when)
    {
        this.inner = inner;
        this.when = when;
    }

    /** A row that does not apply passes. */
    @Override
    public boolean check(AbilityContext ctx) {
        return !this.when.test(ctx) || this.inner.check(ctx);
    }

    @Override
    public void pay(AbilityContext ctx)
    {
        if (this.when.test(ctx)) this.inner.pay(ctx);
    }

    /** Zero while the row does not apply, so a HUD shows what this caster pays. */
    @Override
    public float amount(AbilityContext ctx) {
        return this.when.test(ctx) ? this.inner.amount(ctx) : 0.0f;
    }

    @Override
    public String describe() {
        return this.inner.describe();
    }

    @Override
    public String resource() {
        return this.inner.resource();
    }

    @Override
    public void declare(IntConsumer out) {
        this.inner.declare(out);
    }

    @Override
    public boolean paysAtEnd() {
        return this.inner.paysAtEnd();
    }

    /** Unconditional (asked without a context); an unarmed row simply reads as ready. */
    @Override
    public int cooldownKey() {
        return this.inner.cooldownKey();
    }
}
