package me.antir.abilityframework.builtin.ability3.core.action.control;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Runs its actions in order and FAILS the moment one fails (short-circuit AND): the rest don't
 * run and the failure propagates. Succeeds only if all succeed. A plain action list already
 * behaves this way — {@code And} exists to GROUP a fail-if-any sequence into one composite action
 * so it can be an alternative inside an {@link OrAction} or carry a single inline {@code OnFail}
 * (which then fires if either part fails).
 *
 * <p>JSON: {@code {"Type": "And", "Actions": [ ... ]}}
 */
public class AndAction implements Action
{
    public static final BuilderCodec<AndAction> CODEC = BuilderCodec.builder(AndAction.class, AndAction::new)
        .append(new KeyedCodec<>("Actions", ActionList.CODEC), (a, v) -> a.actions = v, a -> a.actions).add()
        .build();

    private ActionList actions = ActionList.EMPTY;

    public AndAction() {}

    /** Code-authoring: {@code new AndAction(a, b)}. */
    public AndAction(Action... actions) { this.actions = ActionList.of(actions); }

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

    /** Pure when every child is pure — an And of guards may sit in the gate and be probed. */
    @Override
    public boolean sideEffectFree() {
        return actions.allSideEffectFree();
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        // run() already stops on the first failure and leaves ctx.result FAILED (propagates).
        actions.run(ctx);
    }
}
