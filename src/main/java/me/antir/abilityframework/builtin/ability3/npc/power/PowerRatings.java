package me.antir.abilityframework.builtin.ability3.npc.power;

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
 * Pluggable entity power scale for AI comparisons ({@code TargetPowerRatio} condition,
 * and anything else that wants "how strong is that thing"). The framework only knows
 * health; game modules register extra contributors for their own axes (grades, resource
 * pools, titles, ...) and every registered contributor is summed. Registry seam, same
 * shape as the blocking/nameplate provider registries.
 */
public final class PowerRatings
{
    /** One additive axis of an entity's power score. */
    @FunctionalInterface
    public interface Contributor
    {
        double contribute(Ref<EntityStore> entity, ComponentAccessor<EntityStore> accessor);
    }

    private static final Map<String, Contributor> CONTRIBUTORS = new ConcurrentHashMap<>();

    private PowerRatings() {}

    /** Registers (or replaces) a named contributor. */
    public static void register(String id, Contributor contributor)
    {
        CONTRIBUTORS.put(id, contributor);
    }

    public static void unregister(String id)
    {
        CONTRIBUTORS.remove(id);
    }

    /** The entity's summed power score across every registered contributor. */
    public static double powerOf(Ref<EntityStore> entity, ComponentAccessor<EntityStore> accessor)
    {
        double power = 0.0;
        for (Contributor contributor : CONTRIBUTORS.values())
            power += contributor.contribute(entity, accessor);
        return power;
    }

    /** The framework baseline: current health (a hurt entity reads as weaker). */
    public static void registerDefaults()
    {
        register("Health", (entity, accessor) ->
        {
            EntityStatMap stats = accessor.getComponent(entity, EntityStatsModule.get().getEntityStatMapComponentType());
            if (stats == null) return 0.0;
            EntityStatValue health = stats.get(DefaultEntityStatTypes.getHealth());
            return health != null ? health.get() : 0.0;
        });
    }
}
