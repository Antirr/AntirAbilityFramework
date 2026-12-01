package me.antir.abilityframework.builtin.ability.data.actions.control;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.data.XorShiftRandom;

import java.util.concurrent.atomic.AtomicInteger;

/** Shared draw for {@link Chance}, {@link Random} and {@link Roll}, so {@code Stable} means one thing. */
final class Rolls
{
    /** Per-site salt counter. Stable rolls need only differ between sites, not across restarts. */
    private static final AtomicInteger SALTS = new AtomicInteger();

    private Rolls() {}

    /** A fresh non-zero salt for one Stable authored site, taken at compile; 0 marks an unstable one. */
    static long salt(boolean stable) {
        return stable ? SALTS.incrementAndGet() * 0x9E3779B97F4A7C15L : 0L;
    }

    /**
     * A uniform float in {@code [0, 1)}. Unstable draws (salt 0) advance the execution's stream;
     * stable ones hash the cast and caster (not the tick) and draw nothing.
     */
    static float draw(AbilityContext ctx, long salt)
    {
        if (salt == 0L) return ctx.rng().nextFloat();

        // castId holds for the cast's whole life, including a construct's reused beats.
        return XorShiftRandom.unitFloat(
            ctx.cast().castId * 0x9E3779B97F4A7C15L ^ (ctx.getCasterRef().getIndex() + 1L), salt);
    }
}
