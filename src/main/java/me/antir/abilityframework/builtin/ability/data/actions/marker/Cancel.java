package me.antir.abilityframework.builtin.ability.data.actions.marker;

import me.antir.abilityframework.builtin.ability.data.marker.MarkerSignal;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Calls off the event a reaction is reacting to.
 *
 * <pre>
 * "Cancel"
 * </pre>
 *
 * <ul>
 * <li>Only meaningful because reactions run inside the dispatch: on {@code Damaged} the hit lands for
 *     nothing.</li>
 * <li>Does not end the reaction; instructions after it still run.</li>
 * <li>No-op outside a reaction or on a non-cancellable signal (e.g. {@code Died}).</li>
 * </ul>
 */
public final class Cancel implements IAction
{
    private static final Cancel INSTANCE = new Cancel();

    private Cancel() {}

    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out) {
        out.emit(INSTANCE);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        MarkerSignal.Signal signal = ctx.signal();
        if (signal == null || !signal.cancellable) return;

        signal.cancelled = true;
    }
}
