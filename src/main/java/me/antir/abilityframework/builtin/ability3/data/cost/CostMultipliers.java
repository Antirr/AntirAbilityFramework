package me.antir.abilityframework.builtin.ability3.data.cost;

import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Global cost-multiplier seam: content plugins register providers that scale every
 * scalar cost (a "spell cost reduction" stat, a zone discount, a curse doubling costs).
 * Providers multiply together; costs fold the product into
 * {@link IAbilityCost#effectiveAmount} so the activation funnel, mid-execute ApplyCost, channel
 * pulses, and UI previews all see the same number without any of them carrying state.
 *
 * <p>Per-ability modifiers belong on the cost itself (the {@code "Modifier"} calculator
 * field on StatCost/VarCost); providers here apply to <em>all</em> abilities' costs.
 */
public final class CostMultipliers
{
    /** One multiplicative contribution; return 1 to pass through. */
    public interface Provider
    {
        float multiplier(AbilityContext ctx);
    }

    private static final List<Provider> PROVIDERS = new CopyOnWriteArrayList<>();

    private CostMultipliers() {
    }

    public static void register(Provider provider)
    {
        PROVIDERS.add(provider);
    }

    public static void unregister(Provider provider)
    {
        PROVIDERS.remove(provider);
    }

    /** The product of all registered providers; 1 when none are registered. */
    public static float resolve(AbilityContext ctx)
    {
        if (PROVIDERS.isEmpty()) return 1.0f;

        float product = 1.0f;
        for (Provider provider : PROVIDERS) {
            product *= provider.multiplier(ctx);
        }
        return product;
    }
}
