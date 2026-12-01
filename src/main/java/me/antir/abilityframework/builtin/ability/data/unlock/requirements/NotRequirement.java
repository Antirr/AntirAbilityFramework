package me.antir.abilityframework.builtin.ability.data.unlock.requirements;

import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.unlock.IRequirement;
import me.antir.abilityframework.builtin.ability.data.unlock.RequirementContext;
import me.antir.abilityframework.builtin.ability.data.unlock.UnlockCompiler;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Met when the nested requirement is not. Watches exactly the inner requirement's signals.
 *
 * <pre>{@code
 * { "Not": { "Ability": "Heavenly_Restriction" } }
 * { "Not": { "Requirement": { "Grade": "Grade_One" } } }   // the Type-form spelling
 * }</pre>
 *
 * A list inverts the conjunction: {@code Not: [a, b]} is "not (a and b)". "Neither" is {@code Not}
 * around an {@link AnyRequirement}.
 */
public final class NotRequirement implements IRequirement
{
    private final IRequirement inner;

    private NotRequirement(IRequirement inner) {
        this.inner = inner;
    }

    @Nullable
    public static IRequirement compile(@Nullable BsonValue body, AbilityCompile out)
    {
        // The Type form nests its child under "Requirement" (this kind's own field); the key form is inline.
        BsonDocument config = Bson.asDoc(body);
        if (config != null && Bson.has(config, "Requirement")) body = Bson.get(config, "Requirement");

        List<IRequirement> inner = UnlockCompiler.requirements(body, out, "");
        if (inner.isEmpty())
        {
            out.error("Not", "names no requirement to invert");
            return null;
        }

        IRequirement one = AllRequirement.of(inner);
        return one != null ? new NotRequirement(one) : null;
    }

    @Override
    public boolean isMet(RequirementContext ctx) {
        return !this.inner.isMet(ctx);
    }

    @Override
    public void collectSignals(SignalSink sink) {
        this.inner.collectSignals(sink);
    }

    @Nullable
    @Override
    public String describe()
    {
        String phrase = this.inner.describe();
        return phrase != null ? "Without " + phrase : null;
    }

    @Override
    public String toString() {
        return "Not{" + this.inner + "}";
    }
}
