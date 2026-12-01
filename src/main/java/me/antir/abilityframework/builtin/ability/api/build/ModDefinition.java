package me.antir.abilityframework.builtin.ability.api.build;

import me.antir.abilityframework.builtin.ability.data.registry.DefinitionsRegistry;
import org.bson.BsonDocument;

import java.util.List;

/**
 * An ability mod: a document patch merged over each targeted ability with the {@code Parent} merge rules.
 *
 * <pre>{@code
 * Definitions.mod("Keen_Edge")
 *     .displayName("Keen Edge")
 *     .targetTagsAll("Melee")
 *     .max(3)
 *     .stackValue("Bonus", 2, 1)
 *     .patch(patch -> patch.put("Params", new BsonDocument("DamageBonus", new BsonInt32(4))))
 *     .register();
 * }</pre>
 */
public final class ModDefinition extends DefinitionBuilder<ModDefinition>
{
    ModDefinition(DefinitionsRegistry<?> registry, String id, Runnable recompile) {
        super(registry, id, recompile);
    }

    // ======================== TARGETING ========================
    public ModDefinition targetIds(String... abilityIds) {
        return targets(new BsonDocument("Ids", Do.array(List.of(abilityIds))));
    }

    public ModDefinition targetTagsAll(String... tags) {
        return targets(new BsonDocument("All", Do.array(List.of(tags))));
    }

    public ModDefinition targetTagsAny(String... tags) {
        return targets(new BsonDocument("Any", Do.array(List.of(tags))));
    }

    public ModDefinition targetEverything() {
        return set("Targets", "#*");
    }

    public ModDefinition targets(BsonDocument targets) {
        return set("Targets", targets);
    }

    // ======================== STACKING AND ORDER ========================
    /** Merge order among mods on the same ability; lower merges first. */
    public ModDefinition priority(int priority) {
        return set("Priority", priority);
    }

    /** Stack ceiling per entity. */
    public ModDefinition max(int max)
    {
        stacking().put("Max", Do.value(max));
        return this;
    }

    /**
     * A token the patch may splice: {@code first} at one stack, plus {@code step} per extra stack.
     * An undeclared token is a compile error.
     */
    public ModDefinition stackValue(String token, Object first, Object step)
    {
        BsonDocument stacking = stacking();
        BsonDocument values = stacking.containsKey("Values") && stacking.get("Values").isDocument()
            ? stacking.getDocument("Values") : new BsonDocument();
        values.put(token, new BsonDocument("First", Do.value(first)).append("Step", Do.value(step)));
        stacking.put("Values", values);
        return this;
    }

    private BsonDocument stacking()
    {
        if (!this.body.containsKey("Stacking") || !this.body.get("Stacking").isDocument())
        {
            this.body.put("Stacking", new BsonDocument());
        }
        return this.body.getDocument("Stacking");
    }

    // ======================== THE PATCH ========================
    public ModDefinition patch(BsonDocument patch) {
        return set("Patch", patch);
    }

    /** Fills the patch in place. */
    public ModDefinition patch(java.util.function.Consumer<BsonDocument> fill)
    {
        BsonDocument patch = this.body.containsKey("Patch") && this.body.get("Patch").isDocument()
            ? this.body.getDocument("Patch") : new BsonDocument();
        fill.accept(patch);
        return set("Patch", patch);
    }
}
