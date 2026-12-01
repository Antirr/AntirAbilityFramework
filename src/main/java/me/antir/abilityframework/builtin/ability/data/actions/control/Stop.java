package me.antir.abilityframework.builtin.ability.data.actions.control;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Ends the cast here.
 *
 * <pre>
 * { "If": "$Charge &lt; 2", "Then": [ { "Stop": true } ] }
 * </pre>
 */
public final class Stop implements IAction
{
    public static final Stop INSTANCE = new Stop();

    private Stop() {}

    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out) {
        out.emit(INSTANCE);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        ctx.stop(AbilityContext.END_REFUSED);
    }
}
