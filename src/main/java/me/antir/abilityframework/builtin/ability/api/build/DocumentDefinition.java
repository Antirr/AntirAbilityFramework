package me.antir.abilityframework.builtin.ability.api.build;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.registry.DefinitionsRegistry;
import org.bson.BsonArray;
import org.bson.BsonDocument;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Untyped builder for bundles, constructs, markers, reactions and input policies; keys go through
 * {@link #set} and {@link #steps}.
 *
 * <pre>{@code
 * Definitions.bundle("Opener")
 *     .steps("Do", List.of(Do.animation("Draw"), Do.sound("Chant")))
 *     .register();
 *
 * Definitions.marker("Bleeding")
 *     .set("Seconds", 6)
 *     .steps("OnTick", List.of(Do.dealDamage(1).document()))
 *     .register();
 * }</pre>
 */
public final class DocumentDefinition extends DefinitionBuilder<DocumentDefinition>
{
    DocumentDefinition(DefinitionsRegistry<?> registry, String id, Runnable recompile) {
        super(registry, id, recompile);
    }

    /** Appends to a named instruction list ({@code OnSpawn}, {@code OnTick}, {@code Do}), creating it. */
    public DocumentDefinition step(String key, BsonDocument instruction)
    {
        List<BsonDocument> steps = new ArrayList<>();
        if (this.body.containsKey(key) && this.body.get(key).isArray())
        {
            for (org.bson.BsonValue existing : this.body.getArray(key)) steps.add(existing.asDocument());
        }
        steps.add(instruction);
        this.body.put(key, new BsonArray(List.copyOf(steps)));
        return this;
    }

    public DocumentDefinition step(String key, Do.Instr instruction) {
        return step(key, instruction.document());
    }

    public DocumentDefinition step(String key, Consumer<AbilityContext> body) {
        return step(key, Do.code(mint(body)));
    }
}
