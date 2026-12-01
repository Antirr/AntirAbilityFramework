package me.antir.abilityframework.builtin.ability.builtin.abilityradial;

import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import me.antir.abilityframework.builtin.ability.builtin.abilityradial.ability.action.OpenRadialAction;
import me.antir.abilityframework.builtin.ability.builtin.abilityradial.ability.action.OpenSelectorRadialAction;
import me.antir.abilityframework.builtin.ability.builtin.abilityradial.ability.action.OpenStateRadialAction;
import me.antir.abilityframework.builtin.ability.builtin.abilityradial.data.AbilityBarRadial;
import me.antir.abilityframework.builtin.ability.builtin.abilityradial.data.AbilityNodes;
import me.antir.abilityframework.builtin.ability.builtin.abilityradial.data.radial.SummonRadial;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.systems.AbilitySystems;
import me.antir.abilityframework.builtin.radial.RadialHolds;

/**
 * Sub-plugin joining the Radial module (the wheel) and the ability runtime (a slice's name, icon and
 * cooldown). {@link AbilityNodes} is the bridge.
 *
 * <p>Its manifest dependencies are optional: the client cannot see sub-plugins and refuses a mod that
 * hard-depends on one, so the code must tolerate either side being absent.
 */
public final class AbilityRadialModule extends JavaPlugin
{
    public AbilityRadialModule(JavaPluginInit init) {
        super(init);
    }

    @Override
    protected void setup()
    {
        registerHoldKeeper();
        registerRadials();
        registerActions();
    }

    /**
     * Backs {@code "HoldCast": true}: opening a cursor page releases the mouse, which would end the
     * channel the wheel was opened from, so the cast is frozen instead. Without this module
     * {@link RadialHolds} holds nothing and {@code HoldCast} is a no-op.
     */
    private void registerHoldKeeper() {
        RadialHolds.install(AbilitySystems::freeze);
    }

    /** By-name radials, opened by {@code { "Type": "OpenRadial", "Radial": "AbilityBar" }}. */
    private void registerRadials()
    {
        AbilityBarRadial.register();
        SummonRadial.register();
    }

    /**
     * {@code OpenStateRadial} and {@code OpenSelectorRadial} are actions, not registered radials,
     * because their contents and unlock gates come from the casting ability, which exists only inside
     * a cast.
     */
    private void registerActions()
    {
        AbilityVocabulary.registerAction("OpenRadial", OpenRadialAction::compile);
        AbilityVocabulary.registerAction("OpenStateRadial", OpenStateRadialAction::compile);
        AbilityVocabulary.registerAction("OpenSelectorRadial", OpenSelectorRadialAction::compile);
    }
}
