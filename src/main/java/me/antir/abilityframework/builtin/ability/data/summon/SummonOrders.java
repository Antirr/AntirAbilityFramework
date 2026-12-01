package me.antir.abilityframework.builtin.ability.data.summon;

import com.hypixel.hytale.builtin.npccombatactionevaluator.memory.TargetMemory;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatsModule;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nullable;

/**
 * Orders a summon (an engine NPC) to fight by writing the target into its {@link TargetMemory} as the
 * closest known hostile; the engine's combat brain does the rest.
 */
public final class SummonOrders
{
    /** Floor on how long an ordered target is remembered; the Role's own value wins when longer. */
    private static final float MIN_REMEMBER_SECONDS = 30.0f;

    private SummonOrders() {}

    /**
     * @return false when the summon has no combat memory (a non-combat Role), a ref is dead, or the
     *         target is not something the engine's brain can fight (see {@link #canBeFought}).
     */
    public static boolean attack(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> summon,
                                 @Nullable Ref<EntityStore> target)
    {
        if (summon == null || target == null || !summon.isValid() || !target.isValid()) return false;
        if (!canBeFought(access, target)) return false;

        TargetMemory memory = access.getComponent(summon, TargetMemory.getComponentType());
        if (memory == null) return false;

        float remember = Math.max(memory.getRememberFor(), MIN_REMEMBER_SECONDS);
        memory.getKnownHostiles().put(target.getIndex(), remember);
        if (!memory.getKnownHostilesList().contains(target)) memory.getKnownHostilesList().add(target);
        memory.setClosestHostile(target);
        return true;
    }

    /**
     * The target must own an {@code EntityStatMap}. The engine's {@code TargetStatPercentageCondition}
     * reads it behind a bare {@code assert}, so a stat-less target (e.g. a construct) NPEs inside
     * {@code CombatActionEvaluator} on the world thread. All order sites come through here.
     */
    private static boolean canBeFought(ComponentAccessor<EntityStore> access, Ref<EntityStore> target) {
        return access.getComponent(target, EntityStatsModule.get().getEntityStatMapComponentType()) != null;
    }

    public static boolean standDown(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> summon)
    {
        if (summon == null || !summon.isValid()) return false;

        TargetMemory memory = access.getComponent(summon, TargetMemory.getComponentType());
        if (memory == null) return false;

        memory.getKnownHostiles().clear();
        memory.getKnownHostilesList().clear();
        memory.setClosestHostile(null);
        return true;
    }
}
