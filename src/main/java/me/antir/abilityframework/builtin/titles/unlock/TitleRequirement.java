package me.antir.abilityframework.builtin.titles.unlock;

import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.unlock.IRequirement;
import me.antir.abilityframework.builtin.ability.data.unlock.RequirementContext;
import me.antir.abilityframework.builtin.ability.data.unlock.Signals;
import me.antir.abilityframework.builtin.titles.components.TitleComponent;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Met when the entity holds a title:
 *
 * <pre>{@code
 * { "Title": "special_grade" }
 * { "Title": { "Title": "special_grade", "Absent": true } }
 * }</pre>
 *
 * <h2>Why the titles module owns it and not the ability package</h2>
 * {@code Signals} names {@code "Title"} as a kind the titles module defines, and this is that: the
 * unlock layer holds the vocabulary but not the words. The {@code ability} package never learns that
 * titles exist, and a host that strips this module loses the kind and nothing else — the
 * unknown-kind diagnostic names it and the gate is dropped, which is the failure mode a missing
 * content pack should have.
 *
 * <p>Registered from {@code TitlesModule}, and {@code TitleGrantedHandler} raises the matching
 * signal, so a gate waiting on a title opens on the tick the title lands rather than on a sweep.
 */
public final class TitleRequirement implements IRequirement
{
    /** The authored key and the signal kind, so nothing spells either differently. */
    public static final String KIND = "Title";

    private final String titleId;
    private final boolean absent;
    private final String signal;

    private TitleRequirement(String titleId, boolean absent)
    {
        this.titleId = titleId;
        this.absent = absent;
        this.signal = signal(titleId);
    }

    /** The signal raised when a title is granted or taken away. */
    public static String signal(String titleId) {
        return Signals.of(KIND, titleId);
    }

    /** Adds the kind to the unlock vocabulary. Called once, from {@code TitlesModule}. */
    public static void register() {
        AbilityVocabulary.registerRequirement(KIND, TitleRequirement::compile);
    }

    @Nullable
    public static IRequirement compile(@Nullable BsonValue body, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String id = config != null ? Bson.str(config, KIND, "") : Bson.asString(body);
        boolean absent = config != null && Bson.bool(config, "Absent", false);

        if (id == null || id.isEmpty())
        {
            out.error(KIND, "names no title; write \"" + KIND + "\": \"special_grade\"");
            return null;
        }

        // Titles are not indexed when abilities compile, so the id cannot be checked here — an
        // unknown one is simply a title nobody holds, which fails a required gate closed.
        return new TitleRequirement(id, absent);
    }

    @Override
    public boolean isMet(RequirementContext ctx)
    {
        TitleComponent titles = ctx.component(TitleComponent.getComponentType());
        return this.absent != (titles != null && titles.hasTitle(this.titleId));
    }

    @Override
    public void collectSignals(SignalSink sink) {
        sink.watch(this.signal);
    }

    @Nullable
    @Override
    public String describe()
    {
        String name = this.titleId.replace('_', ' ');
        return this.absent ? "Without the title " + name : "Title: " + name;
    }

    @Override
    public String toString() {
        return KIND + "{" + (this.absent ? "not " : "") + this.titleId + "}";
    }
}
