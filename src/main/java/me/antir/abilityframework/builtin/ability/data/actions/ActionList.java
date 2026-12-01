package me.antir.abilityframework.builtin.ability.data.actions;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.phase.Parking;

/**
 * A nested run of instructions: a branch body, a charge step's crossing actions, a channel's pulse.
 *
 * <ul>
 * <li>The compiler keeps a block as a list only when it cannot park. A block containing a
 *     {@link Parking} instruction is lowered into the flat program with jumps, since a list has no
 *     program counter to resume from.</li>
 * <li>{@link #run} stops at the first instruction that ends the cast and propagates the flow, which is
 *     what lets an upkeep be an ordinary cost at the head of a channel's pulse.</li>
 * </ul>
 */
public final class ActionList
{
    public static final ActionList EMPTY = new ActionList(IAction.EMPTY_ARRAY);

    private final IAction[] actions;

    private ActionList(IAction[] actions) {
        this.actions = actions;
    }

    public static ActionList of(IAction... actions) {
        return actions == null || actions.length == 0 ? EMPTY : new ActionList(actions);
    }

    public boolean isEmpty() {
        return this.actions.length == 0;
    }

    public int size() {
        return this.actions.length;
    }

    public IAction at(int index) {
        return this.actions[index];
    }

    /**
     * Runs every instruction in order, preserving the program counter around each (a nested list runs
     * outside the flat code). Enter with the flow at {@link AbilityContext#RUN}; on a stop the flow is
     * left as the stopping instruction set it.
     *
     * @return false when the cast was stopped partway
     */
    public boolean run(AbilityContext ctx)
    {
        for (IAction action : this.actions)
        {
            int pc = ctx.pc;
            action.execute(ctx);
            ctx.pc = pc;
            if (ctx.flow != AbilityContext.RUN) return false;
        }
        return true;
    }

    /** Collects the declared keys of everything in the list, so a nested block reaches the compiler. */
    public void declare(java.util.function.IntConsumer out)
    {
        for (IAction action : this.actions)
            action.declare(out);
    }
}
