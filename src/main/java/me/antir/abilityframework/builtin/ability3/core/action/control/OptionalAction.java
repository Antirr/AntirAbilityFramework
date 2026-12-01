package me.antir.abilityframework.builtin.ability3.core.action.control;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * A partial-failure boundary / try-catch: runs its {@code Actions}; if one of them FAILS (a
 * Require/Fail inside, e.g. a ForEachTarget whose OnFail fails on a miss), the failure is
 * ABSORBED here so the enclosing list keeps running, and the optional {@code OnFail} block runs
 * as the recovery — where you do the next checks or fall back to other actions. The failed
 * try-block's remaining actions never fire; the abort is scoped to this Optional, not the whole
 * cast. This is the "partial failure" to Require/Fail's "fatal failure".
 *
 * <p>OnFail's OWN failure is not absorbed — it propagates (fatal), so a chain of
 * {@code Optional}s nested in each other's OnFail is a fallback ladder that only fails the cast
 * if every rung fails.
 *
 * <p>JSON: {@code {"Type": "Optional", "Actions": [...], "OnFail": [...]}}
 */
public class OptionalAction implements Action
{
    public static final BuilderCodec<OptionalAction> CODEC = BuilderCodec.builder(OptionalAction.class, OptionalAction::new)
        .append(new KeyedCodec<>("Actions", ActionList.CODEC), (a, v) -> a.actions = v, a -> a.actions).add()
        .append(new KeyedCodec<>("OnFail", ActionList.CODEC), (a, v) -> a.onFail = v, a -> a.onFail)
        .documentation("Recovery block run when Actions fails (the failure is absorbed first). Omit to just "
                + "swallow the failure. Its own failure propagates, so nested OnFails form a fallback ladder.").add()
        .build();

    private ActionList actions = ActionList.EMPTY;
    private ActionList onFail = ActionList.EMPTY;

    public OptionalAction() {}

    /** Code-authoring: {@code new OptionalAction(tryThis…).onFail(elseThis…)}. */
    public OptionalAction(Action... actions) { this.actions = ActionList.of(actions); }

    public OptionalAction onFail(Action... actions) { this.onFail = ActionList.of(actions); return this; }

    @Override
    public void link(LinkContext ctx)
    {
        actions.link(ctx, "Actions");
        onFail.link(ctx, "OnFail");
    }

    @Override
    public void compileChildren(ProgramBuilder builder)
    {
        actions.compile(builder);
        onFail.compile(builder);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        actions.run(ctx);
        // Absorb a fatal failure raised inside — the boundary downgrades it to a scoped (partial)
        // stop — then run the recovery block, whose own failure is left to propagate.
        ctx.recover(onFail);
    }
}
