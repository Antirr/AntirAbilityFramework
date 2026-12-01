package me.antir.abilityframework.builtin.ability3.core.action.state;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;

/**
 * Moves the casting ability into another named state (design: per-slot state machine).
 * Runs the current state's OnExit, switches, then the new state's OnEnter. Toggles are
 * two states whose Execute lists each end in a ChangeState to the other.
 *
 * <p>Twin of {@code AbilityActivator.changeState}, which is the same transition for callers
 * with no cast behind them (the mode wheels). They are deliberately NOT one implementation:
 * this one runs the hooks on the CASTING context, so an OnEnter can read the targets, charge
 * level and cast id of the cast that moved the state, and a fresh context would silently empty
 * all three. Keep the ORDER identical in both if either ever changes.
 */
public class ChangeStateAction implements Action
{
    public static final BuilderCodec<ChangeStateAction> CODEC = BuilderCodec.builder(ChangeStateAction.class, ChangeStateAction::new)
        .append(new KeyedCodec<>("State", Codec.STRING, true), (a, v) -> a.state = v, a -> a.state).add()
        .build();

    private String state = "";

    public ChangeStateAction() {}

    public ChangeStateAction(String state)
    {
        this.state = state;
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.slot < 0) return;

        AbilityProgram.State target = ctx.program.state(state);
        if (target == null) return;

        // Per-state gate: refuse the switch when the target state isn't unlocked yet — the state
        // stays put.
        String abilityId = ctx.program.id;
        if (!AbilityBooks.isStateUsable(ctx.commandBuffer, ctx.caster, abilityId, target.index, ctx.program)) return;

        AbilityProgram.State current = ctx.program.state(
            AbilityBooks.state(ctx.commandBuffer, ctx.caster, abilityId, ctx.program.defaultStateName));
        if (current != null) current.onExit.run(ctx);
        AbilityBooks.setState(ctx.commandBuffer, ctx.caster, abilityId, state);
        target.onEnter.run(ctx);
    }
}
