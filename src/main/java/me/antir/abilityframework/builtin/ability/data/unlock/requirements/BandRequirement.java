package me.antir.abilityframework.builtin.ability.data.unlock.requirements;

import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.unlock.IRequirement;
import me.antir.abilityframework.builtin.ability.data.unlock.RequirementContext;
import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * A named value inside a band: {@code AtLeast} inclusive, {@code Below} exclusive. The value's index
 * is resolved per test and cached once found; an unknown id fails closed.
 */
abstract class BandRequirement implements IRequirement
{
    private static final int UNRESOLVED = Integer.MIN_VALUE;

    interface Factory
    {
        BandRequirement make(String id, @Nullable Float atLeast, @Nullable Float below);
    }

    /** The requirement's key, and its {@code toString} label. */
    private final String kind;
    protected final String id;
    @Nullable private final Float atLeast;
    @Nullable private final Float below;

    private int index = UNRESOLVED;

    protected BandRequirement(String kind, String id, @Nullable Float atLeast, @Nullable Float below)
    {
        this.kind = kind;
        this.id = id;
        this.atLeast = atLeast;
        this.below = below;
    }

    /** Reads {@code { "<kind>": "<id>", "AtLeast": n, "Below": n }} or a bare id (which then fails: no bound). */
    @Nullable
    static IRequirement compile(@Nullable BsonValue body, AbilityCompile out, String kind, String noIdError, Factory factory)
    {
        BsonDocument config = Bson.asDoc(body);
        String id = config != null ? Bson.str(config, kind, "") : Bson.asString(body);
        if (id == null || id.isEmpty())
        {
            out.error(kind, noIdError);
            return null;
        }

        Float atLeast = config != null && Bson.has(config, "AtLeast") ? Bson.f(config, "AtLeast", 0f) : null;
        Float below = config != null && Bson.has(config, "Below") ? Bson.f(config, "Below", 0f) : null;
        if (atLeast == null && below == null)
        {
            out.error(kind, "'" + id + "' names no bound; write \"AtLeast\" and/or \"Below\"");
            return null;
        }
        return factory.make(id, atLeast, below);
    }

    /** The value's index for this id, or negative while unknown. */
    protected abstract int lookup();

    /** Whether the entity's value at {@code index} is in band; false when it has none. */
    protected abstract boolean isMet(RequirementContext ctx, int index);

    @Override
    public boolean isMet(RequirementContext ctx)
    {
        if (!ctx.isValid()) return false;

        int index = index();
        return index != UNRESOLVED && isMet(ctx, index);
    }

    private int index()
    {
        if (this.index != UNRESOLVED) return this.index;

        int resolved = lookup();
        if (resolved < 0) return UNRESOLVED;
        return this.index = resolved;
    }

    protected boolean inBand(double current)
    {
        if (this.atLeast != null && current < this.atLeast) return false;
        return this.below == null || current < this.below;
    }

    @Nullable
    @Override
    public String describe()
    {
        String name = this.id.replace('_', ' ');
        if (this.atLeast != null && this.below != null) return name + " " + trim(this.atLeast) + "-" + trim(this.below);
        if (this.atLeast != null) return name + " " + trim(this.atLeast) + "+";
        return this.below != null ? name + " under " + trim(this.below) : name;
    }

    private static String trim(float value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value);
    }

    @Override
    public String toString() {
        return this.kind + "{" + this.id + (this.atLeast != null ? " >=" + this.atLeast : "")
            + (this.below != null ? " <" + this.below : "") + "}";
    }
}
