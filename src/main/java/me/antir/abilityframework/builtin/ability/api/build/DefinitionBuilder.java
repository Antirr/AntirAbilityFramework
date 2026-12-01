package me.antir.abilityframework.builtin.ability.api.build;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.registry.DefinitionsRegistry;
import me.antir.abilityframework.builtin.ability.data.registry.DefinitionsRegistry.Source;
import me.antir.abilityframework.data.asset.DocumentAsset;
import org.bson.BsonArray;
import org.bson.BsonDocument;

import javax.annotation.Nullable;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;

/**
 * A typed builder for the same document a JSON file would hold, so a Java-built definition gets
 * inheritance, mod patches, shadowing and hot reload like a file. Keys without a method go through
 * {@link #set}.
 *
 * @param <S> the concrete builder, so the fluent methods return the right type
 */
public abstract class DefinitionBuilder<S extends DefinitionBuilder<S>>
{
    protected final DefinitionsRegistry<? extends DocumentAsset> registry;
    protected final String id;
    protected final BsonDocument body = new BsonDocument();

    private final Runnable recompile;

    /** Positional callback names, so re-running a registration replaces its bodies. */
    private int callbacks;

    protected DefinitionBuilder(DefinitionsRegistry<? extends DocumentAsset> registry, String id, Runnable recompile)
    {
        if (id == null || id.isEmpty()) throw new IllegalArgumentException("a definition needs an id");

        this.registry = registry;
        this.id = id;
        this.recompile = recompile;
    }

    @SuppressWarnings("unchecked")
    protected final S self() {
        return (S) this;
    }

    public final String id() {
        return this.id;
    }

    /** Registers a lambda step under a callback name minted from the id and step position. */
    protected final String mint(Consumer<AbilityContext> body)
    {
        String name = "code:" + this.id + "#" + this.callbacks++;
        AbilityVocabulary.registerCallback(name, body);
        return name;
    }

    // ======================== COMMON KEYS ========================
    /** May name a file, an item declaration or another code definition; child-wins merge at compile. */
    public S parent(String parentId) {
        return set("Parent", parentId);
    }

    /** Inherit-only: never compiled or usable. */
    public S abstractBase() {
        return set("Abstract", true);
    }

    public S tags(String... tags) {
        return set("Tags", List.of(tags));
    }

    public S displayName(String name) {
        return set("DisplayName", name);
    }

    public S set(String key, @Nullable Object raw)
    {
        this.body.put(key, Do.value(raw));
        return self();
    }

    public S steps(String key, Collection<BsonDocument> steps)
    {
        this.body.put(key, new BsonArray(List.copyOf(steps)));
        return self();
    }

    // ======================== FINISHING ========================
    /** Live, not a copy: mutating it after declaring changes the definition on the next reload. */
    public BsonDocument document() {
        return this.body;
    }

    /**
     * Declares under {@link Source#CODE} and recompiles if the stores have loaded. At setup the
     * recompile is a no-op and the first load event picks it up.
     */
    public void register() {
        register(null);
    }

    /** @param owner a token {@link DefinitionsRegistry#undefineAll} can drop as a set */
    public void register(@Nullable String owner)
    {
        declare(Source.CODE, owner);
        this.recompile.run();
    }

    /** Declares without recompiling, for batch passes that recompile once at the end. */
    public void declare(Source source, @Nullable String owner) {
        this.registry.define(this.id, this.body, source, owner);
    }
}
