package me.antir.abilityframework.builtin.ability.data.actions.control;

import me.antir.abilityframework.builtin.ability.components.AbilityCooldownsComponent;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.actions.resource.ModifyCooldown;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.cooldown.CooldownPool;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Stands the cast down unless something is still recovering.
 *
 * <pre>
 * "OnCooldown"
 * { "OnCooldown": { "Ability": "Void_Burst" } }
 * { "OnCooldown": { "Not": true } }
 * </pre>
 *
 * The has-work test for a {@link ModifyCooldown} inside a {@code Selector}; without it the option
 * would claim every tick. Takes the same {@link ModifyCooldown.Scope}, so guard and work agree.
 */
public final class OnCooldown implements IAction
{
    private final ModifyCooldown.Scope scope;
    private final boolean not;

    public OnCooldown(ModifyCooldown.Scope scope, boolean not)
    {
        this.scope = scope;
        this.not = not;
    }

    /** {@code "OnCooldown"}, or the object form with a scope. */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        out.emit(new OnCooldown(ModifyCooldown.Scope.compile(config, out), Bson.bool(config, "Not", false)));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (recovering(ctx) == this.not)
        {
            if (ctx.blocked == null) ctx.blocked = this.not ? "something is recovering" : "nothing is recovering";
            ctx.stop(AbilityContext.END_REFUSED);
        }
    }

    private boolean recovering(AbilityContext ctx)
    {
        AbilityCooldownsComponent cooldowns = ctx.cooldowns();
        if (cooldowns == null) return false;

        CooldownPool pool = cooldowns.pool();
        long now = ctx.tick();
        int tps = ctx.tps();

        for (int row = 0; row < pool.size(); row++)
        {
            if (!this.scope.covers(pool, row)) continue;

            pool.refresh(row, now, tps);
            if (pool.remaining(row, now) > 0L) return true;
        }
        return false;
    }
}
