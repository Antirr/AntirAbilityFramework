package me.antir.abilityframework.builtin.ability.data.actions.control;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;

/** An unconditional jump (branch tail, loop back edge). Emitted by the compiler, never authored. */
public final class Jump implements IAction
{
    private int target;

    public void setTarget(int target)
    {
        this.target = target;
    }

    public int getTarget() {
        return this.target;
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        ctx.jump(this.target);
    }
}
