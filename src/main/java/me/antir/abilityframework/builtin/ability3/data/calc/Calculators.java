package me.antir.abilityframework.builtin.ability3.data.calc;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Named calculator instances for the string reference form
 * ({@code "Calculator": "FireSpellDamage"}). Content plugins register custom Java
 * calculators here; JSON-composable types go through
 * {@code AbilityRegistries.CALCULATORS} instead.
 *
 * <p>Register during plugin {@code setup()} — names resolve at ability link time, so
 * registering after assets have compiled requires
 * {@code AbilityDefinitions.recompileAll()} to take effect.
 */
public final class Calculators
{
    private static final Map<String, Calculator> BY_NAME = new ConcurrentHashMap<>();

    private Calculators() {}

    public static void register(String name, Calculator calculator)
    {
        BY_NAME.put(name, calculator);
    }

    public static void unregister(String name)
    {
        BY_NAME.remove(name);
    }

    public static Calculator get(String name) {
        return BY_NAME.get(name);
    }
}
