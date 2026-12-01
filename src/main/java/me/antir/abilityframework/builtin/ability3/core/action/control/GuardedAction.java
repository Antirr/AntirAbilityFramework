package me.antir.abilityframework.builtin.ability3.core.action.control;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import me.antir.abilityframework.builtin.ability3.codec.GuardedActionCodec;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * The universal inline failure handler: wraps any action that carries an {@code "OnFail"} key
 * (design: every action can opt into failure handling). If the inner action fails — sets
 * {@code ctx.result != OK} — the failure is absorbed here and {@code OnFail} runs as the
 * recovery; put a {@link FailAction} inside {@code OnFail} to abort the cast after handling.
 *
 * <p>Created at decode time by {@link GuardedActionCodec};
 * authors never name it. Actions that read their own {@code OnFail} (ForEachTarget, Optional)
 * are never wrapped. Zero cost for actions with no {@code OnFail} (they decode unwrapped).
 */
public final class GuardedAction implements Action
{
    private final Action inner;
    private final ActionList onFail;

    public GuardedAction(Action inner, ActionList onFail)
    {
        this.inner = inner;
        this.onFail = onFail;
    }

    public Action inner() {
        return inner;
    }

    public ActionList onFail() {
        return onFail;
    }

    @Override
    public void link(LinkContext ctx)
    {
        inner.link(ctx);
        onFail.link(ctx, "OnFail");
    }

    @Override
    public void compileChildren(ProgramBuilder builder)
    {
        inner.compileChildren(builder);
        onFail.compile(builder);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        inner.execute(ctx);
        // Absorb the inner action's failure and run the recovery; a Fail inside re-propagates.
        ctx.recover(onFail);
    }
}
