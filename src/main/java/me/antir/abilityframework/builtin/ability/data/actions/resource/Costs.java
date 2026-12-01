package me.antir.abilityframework.builtin.ability.data.actions.resource;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

/**
 * A whole {@code Resources} block as one instruction, so it is atomic: every {@link ICost#check} runs
 * before the first {@link ICost#pay}. An unpayable block stops the cast {@code END_UNPAID}.
 */
public final class Costs implements IAction
{
    private final ICost[] costs;

    public Costs(ICost[] costs) {
        this.costs = costs;
    }

    public int size() {
        return this.costs.length;
    }

    public ICost at(int index) {
        return this.costs[index];
    }

    // ======================== AUTHORING ========================
    /**
     * {@code { "Resources": { "Stat": { … }, "Cooldown": 6 } }} at a position, paid when reached. On
     * the certain path it is also hoisted into the activation check; on a path the cast may skip it is
     * not (see {@code AbilityCompile.Reach}).
     */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument block = Bson.asDoc(body);
        if (block == null)
        {
            out.error("Resources", "expects an object of resource names");
            return;
        }

        ICost[] costs = compileBlock(block, out, false);
        if (costs.length == 0) return;

        out.emit(new Costs(costs));
        out.require(costs);
    }

    /**
     * Reads a whole {@code Resources} block into costs, emitting nothing.
     *
     * <pre>
     * "Resources": {
     *   "Stat":     { "Stat": "CursedEnergy", "Amount": "@CastCost" },
     *   "Cooldown": { "Duration": 30, "Pool": 3, "Recover": 8 }
     * }
     * </pre>
     *
     * The key is the registered cost kind; a value may be an array for several of one kind. Errors are
     * diagnostics, never thrown.
     *
     * @param abilityScoped authored at the top of the file (decides a cooldown's row)
     */
    public static ICost[] compileBlock(@Nullable BsonDocument block, AbilityCompile out, boolean abilityScoped)
    {
        if (block == null || block.isEmpty()) return ICost.EMPTY_ARRAY;

        List<ICost> costs = new ArrayList<>();
        out.push("Resources");
        try
        {
            for (Map.Entry<String, BsonValue> entry : block.entrySet())
            {
                if (Bson.isComment(entry.getKey())) continue;

                AbilityVocabulary.CostBuilder builder = AbilityVocabulary.cost(entry.getKey());
                if (builder == null)
                {
                    out.error(entry.getKey(), "no registered resource by that name");
                    continue;
                }

                for (BsonValue authored : Bson.asList(entry.getValue()))
                {
                    out.push(entry.getKey());
                    try
                    {
                        ICost cost = builder.build(authored, out, abilityScoped);
                        if (cost != null) costs.add(conditional(cost, authored, entry.getKey(), out));
                    }
                    catch (RuntimeException e)
                    {
                        out.error("failed to compile: " + e);
                    }
                    finally
                    {
                        out.pop();
                    }
                }
            }
        }
        finally
        {
            out.pop();
        }
        return costs.toArray(ICost.EMPTY_ARRAY);
    }

    /** Wraps a row carrying {@code "When"} in a {@link ConditionalCost}; read here so every kind gets it. */
    private static ICost conditional(ICost cost, @Nullable BsonValue authored, String kind, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(authored);
        if (config == null) return cost;

        BsonValue when = Bson.get(config, "When");
        if (when == null || when.isNull()) return cost;

        return new ConditionalCost(cost, out.predicate(when, kind + ".When"));
    }

    /**
     * Checks a list without paying, naming the first refusal on the context. Run by probes and at
     * activation against {@code Program.requirements}.
     */
    public static boolean checkAll(AbilityContext ctx, ICost[] costs)
    {
        for (ICost cost : costs)
        {
            if (cost.check(ctx)) continue;
            // A cost may have named the specific row or stat itself; describe() is the fallback.
            if (ctx.blocked == null) ctx.blocked = cost.describe();
            return false;
        }
        return true;
    }

    /**
     * Checks this block and, unless probing, pays it. The re-check matters: the gate only promised the
     * cast was affordable when it started.
     */
    @Override
    public void execute(AbilityContext ctx)
    {
        if (!checkAll(ctx, this.costs))
        {
            ctx.stop(AbilityContext.END_UNPAID);
            return;
        }

        if (ctx.probing) return;

        for (ICost cost : this.costs)
            cost.pay(ctx);
    }

    @Override
    public void declare(IntConsumer out)
    {
        for (ICost cost : this.costs)
            cost.declare(out);
    }
}
