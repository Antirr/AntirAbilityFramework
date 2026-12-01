package me.antir.abilityframework.builtin.ability.api.build;

import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.data.registry.DefinitionsRegistry;

/**
 * Entry points for Java-built definitions. Each ends as a document in {@link DefinitionsRegistry}
 * under {@code Source.CODE}, the same table files land in, and wires its kind's recompile.
 *
 * <pre>{@code
 * Definitions.ability("npc_slam").tags("npc").step(Do.animation("Slam")).register();
 * Definitions.mod("Keen_Edge").targetTagsAll("Melee").patch(p -> ...).register();
 * Definitions.bundle("Opener").steps("Do", List.of(Do.sound("Chant"))).register();
 * }</pre>
 */
public final class Definitions
{
    private Definitions() {}

    public static AbilityDefinition ability(String id) {
        return new AbilityDefinition(DefinitionsRegistry.ABILITIES, id, AbilityModule::recompileAbilities);
    }

    public static ModDefinition mod(String id) {
        return new ModDefinition(DefinitionsRegistry.MODS, id, AbilityModule::recompileAbilities);
    }

    public static DocumentDefinition bundle(String id) {
        return new DocumentDefinition(DefinitionsRegistry.BUNDLES, id, AbilityModule::recompileBundles);
    }

    public static DocumentDefinition construct(String id) {
        return new DocumentDefinition(DefinitionsRegistry.CONSTRUCTS, id, AbilityModule::recompileConstructs);
    }

    public static DocumentDefinition marker(String id) {
        return new DocumentDefinition(DefinitionsRegistry.MARKERS, id, AbilityModule::recompileMarkers);
    }

    public static DocumentDefinition reaction(String id) {
        return new DocumentDefinition(DefinitionsRegistry.REACTIONS, id, AbilityModule::recompileReactions);
    }

    public static DocumentDefinition inputPolicy(String id) {
        return new DocumentDefinition(DefinitionsRegistry.INPUT_POLICIES, id, AbilityModule::recompileInputPolicies);
    }
}
