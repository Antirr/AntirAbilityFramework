package me.antir.abilityframework.builtin.ability3.core.action.control;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.CastResult;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Tries each action in order as an ALTERNATIVE and stops at the first that succeeds
 * (short-circuit OR): a failing alternative is absorbed and the next is tried; {@code Or} fails
 * only if EVERY alternative fails. Wrap a multi-step alternative in {@link AndAction}. Combined
 * with the universal inline {@code OnFail}, {@code {"Type":"Or","Actions":[a,b],"OnFail":[...]}}
 * runs the OnFail only when both a and b fail. This is a fallback ladder — the recovering cousin
 * of {@link OptionalAction} (which runs a single block and swallows its failure).
 *
 * <p>JSON: {@code {"Type": "Or", "Actions": [ ... ]}}
 */
public class OrAction implements Action
{
    public static final BuilderCodec<OrAction> CODEC = BuilderCodec.builder(OrAction.class, OrAction::new)
        .append(new KeyedCodec<>("Actions", ActionList.CODEC), (a, v) -> a.actions = v, a -> a.actions).add()
        .build();

    private ActionList actions = ActionList.EMPTY;

    public OrAction() {}

    /** Code-authoring: {@code new OrAction(tryFirst, trySecond)}. */
    public OrAction(Action... actions) { this.actions = ActionList.of(actions); }

    @Override
    public void link(LinkContext ctx)
    {
        actions.link(ctx, "Actions");
    }

    @Override
    public void compileChildren(ProgramBuilder builder)
    {
        actions.compile(builder);
    }

    /** Pure when every alternative is pure — an Or of guards may sit in the gate and be probed. */
    @Override
    public boolean sideEffectFree() {
        return actions.allSideEffectFree();
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        int n = actions.size();
        for (int i = 0; i < n; i++)
        {
            ctx.clearFailure();
            actions.runAt(ctx, i);
            if (ctx.result == CastResult.OK) return; // this alternative succeeded — done
        }
        // every alternative failed: ctx.result still carries the last failure, so Or fails.
    }
}
