package me.antir.abilityframework.builtin.ability3.util;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

/**
 * The one "read an entity's live stat" idiom (StatGuard, FilterTargets, WeightedVolley all
 * re-inlined it): map lookup, slot lookup, value — with a caller-chosen fallback when the
 * entity has no stat map or no such stat (pass {@link Float#NaN} to tell "absent" apart
 * from a real 0).
 */
public final class StatReads
{
    private StatReads() {}

    public static float value(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity, int statIndex, float absent)
    {
        EntityStatMap stats = accessor.getComponent(entity, EntityStatMap.getComponentType());
        EntityStatValue value = stats != null ? stats.get(statIndex) : null;
        return value != null ? value.get() : absent;
    }

    /** The stat's current MAX (same lookup idiom), with a caller-chosen fallback when absent. */
    public static float max(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity, int statIndex, float absent)
    {
        EntityStatMap stats = accessor.getComponent(entity, EntityStatMap.getComponentType());
        EntityStatValue value = stats != null ? stats.get(statIndex) : null;
        return value != null ? value.getMax() : absent;
    }
}
