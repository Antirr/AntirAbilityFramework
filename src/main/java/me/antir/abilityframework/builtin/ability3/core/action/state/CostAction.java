package me.antir.abilityframework.builtin.ability3.core.action.state;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import me.antir.abilityframework.builtin.ability3.data.cost.IAbilityCost;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.CastResult;
import me.antir.abilityframework.builtin.ability3.data.FailReason;

/**
 * THE cost verb (action-only gate design): checks affordability and self-aborts the cast
 * ({@code ctx.result = CANT_AFFORD}) when the caster cannot pay; with {@code Consume: true} it
 * then spends. {@code Consume: false} (the default) NEVER spends — it is the pure
 * affordability gate, legal before the commit marker and probeable by If/Not/the AI.
 *
 * <p>Takes one cost ({@code "Cost"}) or several ({@code "Costs"}) — a multi-cost gate is
 * ATOMIC: every cost is checked before any is spent, so a mixed gate (stat + flag + ref)
 * either pays in full or aborts having touched nothing. A later spend may name only a
 * subset of an earlier gate's costs — check everything up front with {@code Consume: false},
 * then pay the parts wherever they belong:
 *
 * <pre>{ "Type": "Cost", "Costs": [ { "Type": "Stat", "Stat": "Stamina", "Amount": 10 },
 *                                   { "Type": "Flag", "Flag": "Primed" } ], "Consume": true }</pre>
 *
 * <p><b>The split case</b> — {@code "When": "OnExecute"} in a gate means CHECKED HERE, SPENT AT
 * ACTIVATION: the cost gates the press (so a hold never begins unpayable) and is actually taken
 * when the payload runs, re-checked atomically at that moment. Domain Field is the shape it
 * exists for — priced before the chant, paid when the domain opens. Writing the check and the
 * spend as two separate {@code Cost} actions is the thing this replaces: two authored numbers
 * that drift.
 *
 * <pre>"OnStart": [ { "Type": "Cost", "When": "OnExecute", "Costs": [ ... ] } ]</pre>
 *
 * For an unconditional clamped drain that must never gate the cast, use {@code ApplyCost}.
 */
public class CostAction implements Action
{
    private static final IAbilityCost[] NO_COSTS = new IAbilityCost[0];

    public static final BuilderCodec<CostAction> CODEC = BuilderCodec.builder(CostAction.class, CostAction::new)
        .append(new KeyedCodec<>("Cost", AbilityRegistries.COSTS), (a, v) -> a.cost = v, a -> a.cost).add()
        .append(new KeyedCodec<>("Costs", new ArrayCodec<>(AbilityRegistries.COSTS, IAbilityCost[]::new)),
                (a, v) -> a.moreCosts = v, a -> a.moreCosts)
        .documentation("Several costs checked ALL-before-any-spend (atomic); alternative or addition to the singular \"Cost\".").add()
        .append(new KeyedCodec<>("Consume", Codec.BOOLEAN), (a, v) -> a.consume = v != null && v, a -> a.consume)
        .documentation("false (default) = pure affordability check (abort on insufficient, spend nothing); "
                + "true = check then spend (still aborts on insufficient).").add()
        .append(new KeyedCodec<>("When", Codec.STRING), (a, v) -> a.when = v != null ? v : "", a -> a.when)
        .documentation("The SPLIT case, and the only value is \"OnExecute\": this gate checks the cost now and the "
                + "cast spends it when the payload runs (re-checked there). For a cost checked and spent in one "
                + "place — the normal case — omit this and put the action where the payment belongs.").add()
        .build();

    /** The one legal {@code When}: check in the gate, spend when the payload runs. */
    public static final String WHEN_ON_EXECUTE = "OnExecute";

    private IAbilityCost cost;
    private IAbilityCost[] moreCosts;
    private boolean consume;
    private String when = "";
    private transient IAbilityCost[] costs = NO_COSTS;

    public CostAction() {}

    /** Code-authoring: {@code new CostAction(new StatCost("Stamina", ScaledFloat.of(10f)), true)}. */
    public CostAction(IAbilityCost cost, boolean consume)
    {
        this.cost = cost;
        this.consume = consume;
        gather();
    }

    /** Code-authoring, multi-cost: {@code new CostAction(true, statCost, flagCost)}. */
    public CostAction(boolean consume, IAbilityCost... costs)
    {
        this.moreCosts = costs;
        this.consume = consume;
        gather();
    }

    /** Code-authoring: the split case — checked where this sits, spent when the payload runs. */
    public CostAction whenOnExecute()
    {
        this.when = WHEN_ON_EXECUTE;
        return this;
    }

    /**
     * Flattens the authored singular + plural keys into the one array {@code execute} walks.
     * Runs at construction (so a code-authored action is complete without a link pass) and again
     * at link (where the decoded form first has its fields).
     */
    private int gather()
    {
        int count = (cost != null ? 1 : 0) + (moreCosts != null ? moreCosts.length : 0);
        if (count == 0) return 0;
        costs = new IAbilityCost[count];
        int i = 0;
        if (cost != null) costs[i++] = cost;
        if (moreCosts != null) for (IAbilityCost c : moreCosts) costs[i++] = c;
        return count;
    }

    /** The linked costs — the HUD preview harvest reads amounts/affordability through this. */
    public IAbilityCost[] costs() {
        return costs;
    }

    public boolean consume() {
        return consume;
    }

    /** True when this is the split case: checked here, spent when the payload runs. */
    public boolean deferred() {
        return WHEN_ON_EXECUTE.equals(when);
    }

    /** Pure unless it spends HERE — a deferred spend happens at the payload, not in the gate. */
    @Override
    public boolean sideEffectFree() {
        return !consume || deferred();
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (!when.isEmpty() && !deferred())
            ctx.error("unknown Cost \"When\" \"" + when + "\" (the only split point is \"" + WHEN_ON_EXECUTE + "\")");
        if (gather() == 0)
        {
            ctx.error("Cost action needs a \"Cost\" or a non-empty \"Costs\"");
            return;
        }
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
        // A deferred cost checks here and is spent by the payload (the compiler hoisted it onto
        // the move), so it never spends in this call however Consume reads.
        if (!pay(ctx, costs, !deferred() && consume)) return;
    }

    /**
     * LEGACY {@code Upkeep} shim — delete with the key. Folds a channel's per-pulse costs into
     * one atomic {@code Cost} at the head of its tick body, which is what an upkeep now IS: a
     * pulse whose body cannot pay aborts, and an aborting pulse ends the channel.
     */
    public static ActionList foldUpkeep(
            ActionList onTick, IAbilityCost[] upkeep)
    {
        if (upkeep == null || upkeep.length == 0) return onTick;
        Action[] body = onTick.actions();
        Action[] merged = new Action[body.length + 1];
        merged[0] = new CostAction(true, upkeep);
        System.arraycopy(body, 0, merged, 1, body.length);
        return ActionList.of(merged);
    }

    /**
     * The atomic cost step, shared with the deferred spend the payload runs: every cost is
     * checked before any is taken, so a mixed stat + flag + ref cost either pays in full or
     * touches nothing. Returns false having aborted {@code ctx}.
     */
    public static boolean pay(AbilityContext ctx, IAbilityCost[] costs, boolean spend)
    {
        for (IAbilityCost c : costs)
        {
            if (!c.canAfford(ctx))
            {
                // CANT_AFFORD (not the generic FAILED) so gate probes can surface the precise
                // "can't afford the cost" feedback; every abort check tests != OK, never == FAILED.
                ctx.fail(CastResult.CANT_AFFORD, FailReason.COST, c.getClass().getSimpleName(), null);
                return false;
            }
        }
        if (spend) for (IAbilityCost c : costs) c.spend(ctx);
        return true;
    }
}
