package me.antir.abilityframework.builtin.ability.data.actions.control;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Predicate;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Jump-if-false: what an authored {@code If} lowers to. The bodies are compiled inline into the flat
 * program (not nested lists) so a phase inside a branch can park and resume.
 */
public final class Branch implements IAction
{
    private final Predicate predicate;

    /** Where to continue when the test fails: the else body, or past the whole branch. */
    private int target;

    public Branch(Predicate predicate) {
        this.predicate = predicate;
    }

    /** {@code { "If": "$Charge >= 3", "Then": [ … ], "Else": [ … ] }}. */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        Branch test = new Branch(out.predicate(body, "If"));
        out.emit(test);

        out.push("Then");
        out.inline(Bson.get(entry, "Then"));
        out.pop();

        BsonValue otherwise = Bson.get(entry, "Else");
        if (otherwise == null || otherwise.isNull())
        {
            test.setTarget(out.next());
            return;
        }

        Jump over = new Jump();
        out.emit(over);
        test.setTarget(out.next());

        out.push("Else");
        out.inline(otherwise);
        out.pop();
        over.setTarget(out.next());
    }

    /** Compile time only, once the body's length is known. */
    public void setTarget(int target)
    {
        this.target = target;
    }

    public int getTarget() {
        return this.target;
    }

    /** Read by a wheel deciding whether a move is a toggle, and to draw its light. */
    public Predicate getPredicate() {
        return this.predicate;
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (!this.predicate.test(ctx)) ctx.jump(this.target);
    }
}
