package me.antir.abilityframework.builtin.ability.data.query.sources;

import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;

/**
 * The query sources the framework ships: universal shapes only. Domain sets (limbs, factions) are host
 * sources registered through the same call.
 */
public final class BuiltinQuerySources
{
    /**
     * Engine selector ids registered as sources. Listed rather than read from {@code SelectorType.CODEC},
     * which may not be populated yet at setup; resolved at compile, so a dropped id is a load error.
     */
    private static final String[] ENGINE_SELECTORS =
    {
        "Horizontal", "Stab", "Raycast", "AOECircle", "AOECylinder", "Donut"
    };

    private BuiltinQuerySources() {}

    /** Called once from module setup, before anything compiles. */
    public static void register()
    {
        // Ordered nearest-first.
        AbilityVocabulary.registerQuerySource("Ray", RaySource::compile);
        // Swing arc; entities and blocks from one sweep.
        AbilityVocabulary.registerQuerySource("Frustum", FrustumSource::compile);
        // Radius; entities only.
        AbilityVocabulary.registerQuerySource("Sphere", SphereSource::compile);
        // Block positions in a shape; its own source because the cost is categorically higher.
        AbilityVocabulary.registerQuerySource("Volume", VolumeSource::compile);
        // Caster or in-scope subject; the one probeable source.
        AbilityVocabulary.registerQuerySource("Self", SelfSource::compile);
        // Reads an Area's occupant set instead of sweeping.
        AbilityVocabulary.registerQuerySource("Inside", InsideSource::compile);

        // Engine hit detection: oriented frusta, real block hitboxes, known to the client.
        AbilityVocabulary.registerQuerySource("Selector", SelectorSource::compile);
        for (String id : ENGINE_SELECTORS)
            AbilityVocabulary.registerQuerySource(id, (body, out) -> SelectorSource.compile(id, body, out));
    }
}
