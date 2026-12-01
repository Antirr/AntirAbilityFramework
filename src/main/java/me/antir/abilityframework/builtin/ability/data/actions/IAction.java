package me.antir.abilityframework.builtin.ability.data.actions;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.phase.Parking;

import java.util.function.IntConsumer;

/**
 * One instruction; everything an ability file says compiles to these. An action runs to completion
 * within the tick that reached it, unless it also implements {@link Parking}, in which case it leaves
 * the program counter on itself to wait.
 */
public interface IAction
{
    IAction[] EMPTY_ARRAY = new IAction[0];

    void execute(AbilityContext ctx);

    /**
     * Cast-scoped data keys this action needs a slot for. The compiler unions these into
     * {@code DeclaredKeys}, so a cast allocates exactly the floats its program can write.
     */
    default void declare(IntConsumer out) {}
}
