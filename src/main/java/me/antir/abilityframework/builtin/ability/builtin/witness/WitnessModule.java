package me.antir.abilityframework.builtin.ability.builtin.witness;

import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.builtin.witness.components.AbilityWitness;
import me.antir.abilityframework.builtin.ability.builtin.witness.systems.WitnessSystems;
import me.antir.abilityframework.builtin.ability.builtin.witness.unlock.WitnessRequirement;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerLifetime;

import java.util.Set;

/**
 * Sub-plugin for hidden requirements earned by being on the receiving end of an ability (damage
 * landing, an effect applying, or a carried mark). A rule is met once ({@code GLIMPSE}), N distinct
 * times ({@code TALLY}), or unbroken for a stretch ({@code STUDY}).
 *
 * <ul>
 * <li>{@link Witnessing} is the registry and sighting entry point; {@link AbilityWitness} is what the
 *     observer carries.</li>
 * <li>The payout is a handler passed to {@code Witnessing.register}; this module never knows what it
 *     unlocks.</li>
 * <li>The ability-module dependency is optional in the manifest: the client cannot see sub-plugins
 *     and refuses a mod that hard-depends on one.</li>
 * </ul>
 */
public final class WitnessModule extends JavaPlugin
{
    private static WitnessModule instance;

    private ComponentType<EntityStore, AbilityWitness> abilityWitnessComponentType;

    public WitnessModule(JavaPluginInit init)
    {
        super(init);

        instance = this;
    }

    public static WitnessModule get() {
        return instance;
    }

    @Override
    protected void setup()
    {
        registerEntityRegistry(getEntityStoreRegistry());

        // Installed here so a build without this module reports an unknown requirement kind rather
        // than failing to link.
        WitnessRequirement.install();
    }

    private void registerEntityRegistry(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        // Earned requirements are permanent, so no CLEAR_ON_DEATH/EXPIRE. TICK drives sustained
        // studies; WitnessSystems.Death clears only in-flight studies.
        this.abilityWitnessComponentType = AbilityModule.registerMarker(entityRegistry, AbilityWitness.class, "AbilityWitness", AbilityWitness.CODEC, Set.of(MarkerLifetime.TICK));
        entityRegistry.registerSystem(new WitnessSystems.Death());
    }

    public ComponentType<EntityStore, AbilityWitness> getAbilityWitnessComponentType() {
        return this.abilityWitnessComponentType;
    }
}
