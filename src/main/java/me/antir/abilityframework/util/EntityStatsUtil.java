package me.antir.abilityframework.util;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;

public final class EntityStatsUtil
{
    public static EntityStatValue getStatFor(@Nonnull Ref<EntityStore> entityRef, @Nonnull ComponentAccessor<EntityStore> accessor, String statName)
    {
        var statMap = accessor.getComponent(entityRef, EntityStatMap.getComponentType());
        if (statMap == null) return null;
        return getStat(statMap, statName);
    }

    public static EntityStatValue getStatFor(@Nonnull Ref<EntityStore> entityRef, @Nonnull ComponentAccessor<EntityStore> accessor, int statIndex)
    {
        var statMap = accessor.getComponent(entityRef, EntityStatMap.getComponentType());
        if (statMap == null) return null;
        return getStat(statMap, statIndex);
    }

    public static EntityStatValue getStat(@Nonnull EntityStatMap statMap, String statName) {
        return getStat(statMap, getStatIndex(statName));
    }

    public static EntityStatValue getStat(@Nonnull EntityStatMap statMap, int statIndex)
    {
        if (statIndex == Integer.MIN_VALUE) return null;
        return statMap.get(statIndex);
    }

    public static int getStatIndex(String statName) {
        return EntityStatType.getAssetMap().getIndex(statName);
    }
}
