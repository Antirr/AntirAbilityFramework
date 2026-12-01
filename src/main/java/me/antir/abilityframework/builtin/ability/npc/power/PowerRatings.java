package me.antir.abilityframework.builtin.ability.npc.power;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatsModule;
import com.hypixel.hytale.server.core.modules.entitystats.asset.DefaultEntityStatTypes;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Entity power for AI comparisons ({@code TargetPowerRatio}): the sum of registered contributors. The
 * framework registers only current health; a host whose own score already weighs health should
 * unregister {@link #HEALTH}, since contributors add.
 */
public final class PowerRatings
{
    @FunctionalInterface
    public interface Contributor
    {
        double contribute(Ref<EntityStore> entity, ComponentAccessor<EntityStore> access);
    }

    public static final String HEALTH = "Health";

    private static final Map<String, Contributor> CONTRIBUTORS = new ConcurrentHashMap<>();

    private PowerRatings() {}

    /** Registers or replaces. */
    public static void register(String id, Contributor contributor) {
        CONTRIBUTORS.put(id, contributor);
    }

    public static void unregister(String id) {
        CONTRIBUTORS.remove(id);
    }

    public static double powerOf(Ref<EntityStore> entity, ComponentAccessor<EntityStore> access)
    {
        double power = 0.0;
        for (Contributor contributor : CONTRIBUTORS.values())
            power += contributor.contribute(entity, access);
        return power;
    }

    public static void registerDefaults()
    {
        register(HEALTH, (entity, access) ->
        {
            EntityStatMap stats = access.getComponent(entity, EntityStatsModule.get().getEntityStatMapComponentType());
            if (stats == null) return 0.0;

            EntityStatValue health = stats.get(DefaultEntityStatTypes.getHealth());
            return health != null ? health.get() : 0.0;
        });
    }
}
