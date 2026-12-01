package me.antir.abilityframework.builtin.ability.data.query;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * What the world allows a cast to reach (as opposed to the range a query asks for), e.g. nothing
 * outside a sealed dome the caster is inside. Consulted in {@link QueryCollector#offer}, the funnel
 * every entity candidate passes through, so it covers every source and verb.
 *
 * <ul>
 * <li>The framework registers none.</li>
 * <li>Only for world-imposed constraints; team rules and friendly fire belong in the query's
 *     {@code Where}.</li>
 * </ul>
 */
public interface Reach
{
    /**
     * Asked per candidate after the authored filter and before sight, so answer true cheaply when
     * irrelevant. Denial is silent: the target is simply not found.
     */
    boolean allows(@Nonnull AbilityContext ctx, @Nonnull Ref<EntityStore> target);

    // ======================== REGISTRY ========================
    /** Copy-on-write; written at setup, read on the query path. */
    final class Policies
    {
        private static volatile Reach[] installed = new Reach[0];

        private Policies() {}

        /** Setup-time and additive; order is irrelevant (every policy must allow). */
        public static synchronized void add(@Nullable Reach policy)
        {
            if (policy == null) return;

            for (Reach existing : installed)
            {
                if (existing == policy) return;
            }

            Reach[] grown = Arrays.copyOf(installed, installed.length + 1);
            grown[installed.length] = policy;
            installed = grown;
        }

        public static boolean allowed(@Nonnull AbilityContext ctx, @Nonnull Ref<EntityStore> target)
        {
            Reach[] snapshot = installed;
            if (snapshot.length == 0) return true;

            for (Reach policy : snapshot)
            {
                if (!policy.allows(ctx, target)) return false;
            }
            return true;
        }
    }
}
