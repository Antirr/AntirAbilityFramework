package me.antir.abilityframework.builtin.ability.data.unlock.requirements;

import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.unlock.IRequirement;
import me.antir.abilityframework.builtin.ability.data.unlock.RequirementContext;
import me.antir.abilityframework.builtin.ability.data.unlock.UnlockCompiler;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Met when every nested requirement is met:
 *
 * <pre>{@code
 * { "All": [ { "Ability": "Pull_Orb" }, { "Grade": "Grade_One" } ] }
 * }</pre>
 *
 * Useful inside an {@link AnyRequirement}, where each option is a single requirement; a top-level list
 * is already a conjunction.
 */
public final class AllRequirement implements IRequirement
{
    private final IRequirement[] terms;

    private AllRequirement(IRequirement[] terms) {
        this.terms = terms;
    }

    @Nullable
    public static IRequirement compile(@Nullable BsonValue body, AbilityCompile out)
    {
        // No path segment: the builder already runs under "All".
        List<IRequirement> terms = UnlockCompiler.requirements(body, out, "");
        if (terms.isEmpty())
        {
            out.error("All", "lists no requirements; write the conditions it should require");
            return null;
        }

        return of(terms);
    }

    /** The conjunction of already-compiled terms; a single term is returned unwrapped. */
    @Nullable
    static IRequirement of(List<IRequirement> terms)
    {
        if (terms.isEmpty()) return null;
        if (terms.size() == 1) return terms.get(0);
        return new AllRequirement(terms.toArray(IRequirement.EMPTY_ARRAY));
    }

    @Override
    public boolean isMet(RequirementContext ctx)
    {
        for (IRequirement term : this.terms)
        {
            if (!term.isMet(ctx)) return false;
        }
        return true;
    }

    @Override
    public void collectSignals(SignalSink sink)
    {
        for (IRequirement term : this.terms)
            term.collectSignals(sink);
    }

    @Nullable
    @Override
    public String describe()
    {
        StringBuilder builder = new StringBuilder();
        for (IRequirement term : this.terms)
        {
            String phrase = term.describe();
            if (phrase == null) continue;
            if (builder.length() > 0) builder.append(" and ");
            builder.append(phrase);
        }
        return builder.length() > 0 ? builder.toString() : null;
    }

    @Override
    public String toString() {
        return "All" + java.util.Arrays.toString(this.terms);
    }
}
