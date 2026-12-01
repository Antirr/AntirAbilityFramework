package me.antir.abilityframework.builtin.ability.data.actions.control;

import com.hypixel.hytale.logger.HytaleLogger;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.function.Consumer;

/**
 * Runs a Java body registered under a name.
 *
 * <pre>
 * { "Code": "jjh:reverse_flow" }
 * </pre>
 *
 * The escape hatch for work that is genuinely code.
 *
 * <ul>
 * <li>A name, not a lambda: a Java-built definition's lambda is registered under a minted name, so
 *     the ability stays a document (inheritable, patchable, shadowable).</li>
 * <li>The name is interned at compile even if nothing has registered it yet. An unfilled index logs
 *     once and is skipped, so an unloaded sub-plugin cannot take a technique out of the game.</li>
 * </ul>
 */
public final class Code implements IAction
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    /** Interned via {@link AbilityVocabulary#internCallback}. */
    private final int callback;

    /** So a missing body is logged once. */
    private volatile boolean warned;

    private Code(int callback) {
        this.callback = callback;
    }

    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        String name = body != null && body.isString() ? body.asString().getValue() : "";
        if (name.isEmpty())
        {
            out.error("Code", "needs the name of a body registered with AbilityVocabulary.registerCallback,"
                + " for example \"Code\": \"jjh:reverse_flow\"");
            return;
        }

        out.emit(new Code(AbilityVocabulary.internCallback(name)));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        Consumer<AbilityContext> fn = AbilityVocabulary.callback(this.callback);
        if (fn == null)
        {
            if (!this.warned)
            {
                this.warned = true;
                LOGGER.atWarning().log("ability: no body is registered for callback '%s'; the instruction"
                    + " is skipped", AbilityVocabulary.callbackName(this.callback));
            }
            return;
        }

        fn.accept(ctx);
    }
}
