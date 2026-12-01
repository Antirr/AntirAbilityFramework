package me.antir.abilityframework.builtin.ability7.builtin.abilityradial;

import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.builtin.abilityradial.data.AbilityNodes;
import me.antir.abilityframework.builtin.ability7.builtin.abilityradial.data.LoadoutRadial;
import me.antir.abilityframework.builtin.ability7.builtin.abilityradial.data.SummonRadial;
import me.antir.abilityframework.builtin.ability7.builtin.abilityradial.op.RadialOps;
import me.antir.abilityframework.builtin.ability7.ext.AbilityExtensions;

/**
 * Sub-plugin joining the Radial module (the wheel) and ability7 (a slice's name, icon, cooldown and
 * press). {@link AbilityNodes} is the bridge; the gen-4 counterpart is {@code builtin.ability.builtin.abilityradial}.
 *
 * <p>Its manifest dependencies are optional: the client cannot see sub-plugins and refuses a mod that
 * hard-depends on one, so the code must tolerate either side being absent.
 *
 * <p>No hold keeper ({@code RadialHolds.install}): ability7 casts cannot be frozen, so a held move
 * ({@code Until: Release}) still ends when a wheel opened from it takes the mouse.
 */
public final class Ability7RadialModule extends JavaPlugin
{
    public Ability7RadialModule(JavaPluginInit init) {
        super(init);
    }

    @Override
    protected void setup()
    {
        registerRadials();
        registerOps(Ability7.extensions());
    }

    /** By-name radials, opened by {@code { "OpenRadial": "A7Loadout" }} or any radial opener interaction. */
    private void registerRadials()
    {
        LoadoutRadial.register();
        SummonRadial.register();
    }

    /**
     * The mode and toggle wheels are ops, not registered radials, because their contents come from the
     * casting ability's resolved modes. Registered before assets load, so abilities can use them.
     */
    private void registerOps(AbilityExtensions ext)
    {
        ext.op("OpenRadial", RadialOps.OpenRadialSpec.CODEC, "Radial");
        ext.op("OpenModeRadial", RadialOps.OpenModeRadialSpec.CODEC, "Title");
        ext.op("OpenToggleRadial", RadialOps.OpenToggleRadialSpec.CODEC, "Mode");
    }
}
