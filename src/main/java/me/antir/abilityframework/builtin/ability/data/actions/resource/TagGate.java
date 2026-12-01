package me.antir.abilityframework.builtin.ability.data.actions.resource;

import me.antir.abilityframework.builtin.ability.components.AbilityCooldownsComponent;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.program.Program;

import javax.annotation.Nullable;

/**
 * Refuses while any tag cooldown row covers the running {@link Program}'s tags. Added to every tagged
 * ability's requirements at compile, since the gated abilities never mention the row.
 */
public final class TagGate implements ICost
{
    public static final TagGate INSTANCE = new TagGate();

    private TagGate() {}

    @Override
    public boolean check(AbilityContext ctx)
    {
        Program program = ctx.program();
        if (program == null || program.tags().isEmpty()) return true;

        AbilityCooldownsComponent cooldowns = ctx.cooldowns();
        String blocking = cooldowns == null ? null
            : cooldowns.tagBlocked(program.tags(), ctx.tick(), ctx.tps());
        if (blocking != null)
        {
            // Named here: the instance is shared, so describe() cannot say which row.
            ctx.blocked = "cooldown " + blocking;
            return false;
        }

        // A tag row owed by a cast still in flight gates too, closing the deferred-arming window.
        CooldownCost owed = ctx.owedGatingInFlight(program.tags());
        if (owed == null) return true;

        ctx.blocked = owed.describe() + " (in use)";
        return false;
    }

    /** A tag row is armed by whatever declared it, never by what it gates. */
    @Override
    public void pay(AbilityContext ctx) {}

    @Override
    public String describe() {
        return "a shared cooldown";
    }

    /** Ticks left on whatever tag row covers this cast. */
    public static long remaining(AbilityContext ctx, @Nullable Program program)
    {
        if (program == null || program.tags().isEmpty()) return 0L;
        AbilityCooldownsComponent cooldowns = ctx.cooldowns();
        return cooldowns == null ? 0L : cooldowns.tagRemaining(program.tags(), ctx.tick(), ctx.tps());
    }
}
