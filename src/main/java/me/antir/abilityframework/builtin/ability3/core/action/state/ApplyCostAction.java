package me.antir.abilityframework.builtin.ability3.core.action.state;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import me.antir.abilityframework.builtin.ability3.data.cost.IAbilityCost;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * The unconditional DRAIN verb: spends a cost wherever it sits in the program — mid-Execute,
 * on a state's OnExit (pay-on-end), per channel pulse — from the caster, clamping at zero,
 * and NEVER aborts the cast. Distinct from the self-guarding {@link CostAction} ("Cost"),
 * which checks affordability and fails the cast when the caster can't pay: reach for
 * ApplyCost when the drain must always land (a stability drain that bottoms out at 0),
 * for IAbilityCost when affordability gates the cast.
 *
 * <p>Takes one cost ({@code "Cost"}) or several ({@code "Costs"}) — all are spent, no checks.
 */
public class ApplyCostAction implements Action
{
    private static final IAbilityCost[] NO_COSTS = new IAbilityCost[0];

    public static final BuilderCodec<ApplyCostAction> CODEC = BuilderCodec.builder(ApplyCostAction.class, ApplyCostAction::new)
        .append(new KeyedCodec<>("Cost", AbilityRegistries.COSTS), (a, v) -> a.cost = v, a -> a.cost).add()
        .append(new KeyedCodec<>("Costs", new ArrayCodec<>(AbilityRegistries.COSTS, IAbilityCost[]::new)),
                (a, v) -> a.moreCosts = v, a -> a.moreCosts)
        .documentation("Several costs, all spent unconditionally; alternative or addition to the singular \"Cost\".").add()
        .build();

    private IAbilityCost cost;
    private IAbilityCost[] moreCosts;
    private transient IAbilityCost[] costs = NO_COSTS;

    public ApplyCostAction() {}

    public ApplyCostAction(IAbilityCost cost)
    {
        this.cost = cost;
    }

    @Override
    public void link(LinkContext ctx)
    {
        int count = (cost != null ? 1 : 0) + (moreCosts != null ? moreCosts.length : 0);
        if (count == 0)
        {
            ctx.error("ApplyCost action needs a \"Cost\" or a non-empty \"Costs\"");
            return;
        }
        costs = new IAbilityCost[count];
        int i = 0;
        if (cost != null) costs[i++] = cost;
        if (moreCosts != null) for (IAbilityCost c : moreCosts) costs[i++] = c;
        for (int j = 0; j < costs.length; j++)
        {
            ctx.push(costs.length == 1 ? "Cost" : "Costs[" + j + "]");
            costs[j].link(ctx);
            ctx.pop();
        }
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        for (IAbilityCost c : costs) c.spend(ctx);
    }
}
