package me.antir.abilityframework.builtin.ability.data.unlock.requirements;

import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.unlock.IRequirement;
import me.antir.abilityframework.builtin.ability.data.unlock.RequirementContext;
import me.antir.abilityframework.builtin.ability.data.unlock.UnlockCompiler;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Met when ANY of its children is:
 *
 * <pre>{@code
 * { "Any": [ { "Ability": "Pull_Orb" }, { "Ability": "Push_Orb" } ] }
 * }</pre>
 *
 * Watches the union of its children's signals: any arm can flip an OR.
 */
public final class AnyRequirement implements IRequirement
{
    private final IRequirement[] options;

    private AnyRequirement(IRequirement[] options) {
        this.options = options;
    }

    @Nullable
    public static IRequirement compile(@Nullable BsonValue body, AbilityCompile out)
    {
        // No path segment: the builder already runs under "Any".
        List<IRequirement> options = UnlockCompiler.requirements(body, out, "");
        if (options.isEmpty())
        {
            out.error("Any", "lists no requirements; an empty Any can never be satisfied");
            return null;
        }

        if (options.size() == 1) return options.get(0);
        return new AnyRequirement(options.toArray(IRequirement.EMPTY_ARRAY));
    }

    @Override
    public boolean isMet(RequirementContext ctx)
    {
        for (IRequirement option : this.options)
        {
            if (option.isMet(ctx)) return true;
        }
        return false;
    }

    @Override
    public void collectSignals(SignalSink sink)
    {
        for (IRequirement option : this.options)
            option.collectSignals(sink);
    }

    @Override
    public String describe()
    {
        StringBuilder text = new StringBuilder();
        for (IRequirement option : this.options)
        {
            String described = option.describe();
            if (described == null || described.isEmpty()) continue;
            if (text.length() > 0) text.append(" or ");
            text.append(described);
        }
        return text.length() == 0 ? null : text.toString();
    }

    @Override
    public String toString() {
        return "Any" + java.util.Arrays.toString(this.options);
    }
}
