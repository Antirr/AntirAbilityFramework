package me.antir.abilityframework.builtin.ability3.core.spawn;

import me.antir.abilityframework.builtin.ability3.data.CodecResolvers.LinkedStrategy;
import me.antir.abilityframework.builtin.ability3.core.registry.NamedRegistry;

/**
 * The spawn-strategy registries (design doc 4.6): the vocabularies that used to be
 * hardcoded enums on SpawnConstructAction, now open name → instance registries so a
 * content plugin can add a placement/aim/cap/owner-lost strategy without touching core.
 * Abilities reference entries as bare strings;
 * {@link LinkedStrategy} resolves them
 * at link-time decode.
 */
public final class SpawnStrategies
{
    public static final NamedRegistry<PlacementStrategy> PLACEMENTS = new NamedRegistry<>("Placement");
    public static final NamedRegistry<AimStrategy> AIMS = new NamedRegistry<>("Aim");
    public static final NamedRegistry<CapPolicy> CAP_POLICIES = new NamedRegistry<>("CapPolicy");
    public static final NamedRegistry<OwnerLostPolicy> OWNER_LOST_POLICIES = new NamedRegistry<>("OwnerLostPolicy");

    private SpawnStrategies() {}

    /** Registers the built-ins; called from AbilityRegistries.bootstrap(). Idempotent. */
    public static void bootstrap()
    {
        PLACEMENTS.register("Caster", Placements.CASTER);
        PLACEMENTS.register("LookPoint", Placements.LOOK_POINT);
        PLACEMENTS.register("FirstTarget", Placements.FIRST_TARGET);

        AIMS.register("CasterLook", Aims.CASTER_LOOK);
        AIMS.register("ToFirstTarget", Aims.TO_FIRST_TARGET);

        CAP_POLICIES.register("Fail", CapPolicies.FAIL);
        CAP_POLICIES.register("ReplaceOldest", CapPolicies.REPLACE_OLDEST);

        // Off values() so a built-in's registered name can only ever come from its own constant.
        for (OwnerLostPolicies policy : OwnerLostPolicies.values())
            OWNER_LOST_POLICIES.register(policy.policyName(), policy);
    }
}
