package me.antir.abilityframework.builtin.ability3.component.construct;

import com.hypixel.hytale.builtin.npccombatactionevaluator.memory.TargetMemory;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatsModule;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

/**
 * Shared "make this summon attack that entity" plumbing, used by the CommandSummon action
 * (direct order) and the assist system (auto-aggro). Drives the engine combat AI by writing
 * the NPC's {@link TargetMemory}: the target is registered as a known hostile and set as the
 * closest hostile, which the combat-action evaluator then paths to and attacks.
 */
public final class SummonCommands
{
    private static final float MIN_REMEMBER_SECONDS = 30.0f;

    private SummonCommands() {}

    /**
     * @return false if the summon has no combat TargetMemory (non-combat role), a ref is dead, or the
     *         target carries no stats for the evaluator to read.
     */
    public static boolean directAttack(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> summon, Ref<EntityStore> target)
    {
        if (summon == null || target == null || !summon.isValid() || !target.isValid()) return false;

        // A target with no EntityStatMap crashes the engine's own combat conditions, which read it
        // behind an assert and so dereference null in a shipping server, killing the world thread.
        // The engine only ever files NPCs and players here; an order can name a statless CONSTRUCT.
        // Same guard, same reason as the gen-4 SummonOrders.canBeFought, which explains it in full.
        if (accessor.getComponent(target, EntityStatsModule.get().getEntityStatMapComponentType()) == null) return false;

        TargetMemory memory = accessor.getComponent(summon, TargetMemory.getComponentType());
        if (memory == null) return false;

        float remember = Math.max(memory.getRememberFor(), MIN_REMEMBER_SECONDS);
        memory.getKnownHostiles().put(target.getIndex(), remember);
        if (!memory.getKnownHostilesList().contains(target)) memory.getKnownHostilesList().add(target);
        memory.setClosestHostile(target);
        return true;
    }

    /** Clears a summon's combat target (stand down). */
    public static void standDown(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> summon)
    {
        if (summon == null || !summon.isValid()) return;
        TargetMemory memory = accessor.getComponent(summon, TargetMemory.getComponentType());
        if (memory == null) return;
        memory.getKnownHostiles().clear();
        memory.getKnownHostilesList().clear();
        memory.setClosestHostile(null);
    }
}
