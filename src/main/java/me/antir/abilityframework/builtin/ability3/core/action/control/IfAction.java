package me.antir.abilityframework.builtin.ability3.core.action.control;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.CastResult;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Branches on a GUARD ACTION run as a pure PROBE: {@code ctx.result} is saved, the guard
 * runs, "did it flip to FAILED" picks the branch, and the result is restored — the probe
 * never commits the abort. The probed guard must be {@code sideEffectFree} (link-checked);
 * for a mutating check ({@code OncePerCast}, {@code Charges}) use {@code Optional} instead.
 *
 * <p>JSON: {@code {"Type": "If", "If": {"Type": "Sneaking"}, "Then": [...], "Else": [...]}}
 */
public class IfAction implements Action
{
    public static final BuilderCodec<IfAction> CODEC = BuilderCodec.builder(IfAction.class, IfAction::new)
        .append(new KeyedCodec<>("If", AbilityRegistries.ACTIONS, true), (a, v) -> a.guard = v, a -> a.guard).add()
        .append(new KeyedCodec<>("Then", ActionList.CODEC), (a, v) -> a.then = v, a -> a.then).add()
        .append(new KeyedCodec<>("Else", ActionList.CODEC), (a, v) -> a.otherwise = v, a -> a.otherwise).add()
        .build();

    private Action guard;
    private ActionList then = ActionList.EMPTY;
    private ActionList otherwise = ActionList.EMPTY;

    public IfAction() {}

    public IfAction(Action guard, ActionList then, ActionList otherwise)
    {
        this.guard = guard;
        this.then = then;
        this.otherwise = otherwise;
    }

    /** Code-authoring: {@code new IfAction(new FlagGuard("BlueAttuned")).then(…).otherwise(…)}. */
    public IfAction(Action guard) { this.guard = guard; }

    public IfAction then(Action... actions) { this.then = ActionList.of(actions); return this; }
    public IfAction otherwise(Action... actions) { this.otherwise = ActionList.of(actions); return this; }

    /** The probed guard, or null on a mis-authored branch that never linked. */
    public Action guard() {
        return guard;
    }

    public ActionList then() {
        return then;
    }

    public ActionList otherwise() {
        return otherwise;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (guard == null) ctx.error("If action is missing its \"If\" guard");
        else
        {
            ctx.push("If");
            guard.link(ctx);
            if (!guard.sideEffectFree())
                ctx.error("If can only probe a side-effect-free guard action — for a mutating "
                    + "check (OncePerCast, Charges) wrap the block in Optional instead");
            ctx.pop();
        }
        then.link(ctx, "Then");
        otherwise.link(ctx, "Else");
    }

    @Override
    public void compileChildren(ProgramBuilder builder)
    {
        if (guard != null) guard.compileChildren(builder);
        then.compile(builder);
        otherwise.compile(builder);
    }

    /**
     * Pure when the probed guard AND both branches are pure — the same rule And/Or follow. A
     * CONDITIONAL PEEK (an {@code If} whose branches only hold guards or {@code Consume: false}
     * costs) is therefore legal in a move's {@code OnStart} gate, and safe for
     * {@code precheckMove}/the AI to probe. An {@code If} that spends or spawns in either branch
     * stays impure and still has to sit in the payload.
     */
    @Override
    public boolean sideEffectFree() {
        return guard != null && guard.sideEffectFree() && then.allSideEffectFree() && otherwise.allSideEffectFree();
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        boolean pass = true;
        if (guard != null)
        {
            CastResult saved = ctx.result;
            guard.execute(ctx);
            pass = ctx.result == CastResult.OK;
            ctx.result = saved; // restore — the probe never commits the abort
        }
        if (pass) then.run(ctx);
        else otherwise.run(ctx);
    }
}
