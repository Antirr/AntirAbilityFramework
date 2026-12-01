package me.antir.abilityframework.builtin.ability3.core.action.guard;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.data.FailReason;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.core.query.TargetQuery;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Passes when a target query finds at least {@code AtLeast} matches — the "is there
 * something to act on" gate. At the head of a program it stops the cast before anything
 * winds up or spends: arcane_blue_move requires an owned arcane_blue construct under the
 * crosshair before its channel may even begin. The gather is scoped: the incoming target
 * buffer is restored afterwards, so this is a pure probe.
 *
 * <pre>{ "Type": "Query", "AtLeast": 1,
 *   "Query": { "Type": "Raycast", "Distance": 30, "Filter": { "OwnedByCaster": true, "Group": "arcane_blue" } } }</pre>
 */
public class QueryGuard implements Action
{
    public static final BuilderCodec<QueryGuard> CODEC = BuilderCodec.builder(QueryGuard.class, QueryGuard::new)
        .append(new KeyedCodec<>("Query", AbilityRegistries.QUERIES, true), (c, v) -> c.query = v, c -> c.query).add()
        .append(new KeyedCodec<>("AtLeast", ScaledFloat.CODEC), (c, v) -> c.atLeast = v != null ? v : ScaledFloat.of(1), c -> c.atLeast)
        .documentation("Minimum number of matches for the guard to pass (default 1).").add()
        .build();

    private TargetQuery query;
    private ScaledFloat atLeast = ScaledFloat.of(1);

    public QueryGuard() {}

    /** Code-authoring: {@code new QueryGuard(new RayQuery(ScaledFloat.of(6f), 1f))}. */
    public QueryGuard(TargetQuery query) { this.query = query; }

    public QueryGuard atLeast(int atLeast) { this.atLeast = ScaledFloat.of(atLeast); return this; }

    @Override
    public boolean sideEffectFree() {
        return true;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (query == null)
        {
            ctx.error("Query guard is missing its \"Query\"");
            return;
        }
        ctx.push("Query");
        query.link(ctx);
        ctx.pop();
        atLeast.resolve(ctx, "AtLeast");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        // The gather is scoped: the incoming target buffer is restored afterwards.
        AbilityContext.SavedTargets saved = ctx.saveTargets();

        ctx.clearTargets();
        query.gather(ctx);
        int found = ctx.targetCount;

        ctx.restoreTargets(saved);

        if (found < (int) Math.round(this.atLeast.value(ctx))) ctx.fail(FailReason.NO_TARGETS, "Query");
    }
}
