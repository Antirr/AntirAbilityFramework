package me.antir.abilityframework.builtin.ability3.util;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.core.AbilityHooks;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityExperienceEvent;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityLevelUpEvent;

import javax.annotation.Nullable;

/**
 * THE experience funnel: every grant — actions, commands, plugin API — lands here so
 * the event contract holds everywhere. {@link AbilityExperienceEvent} fires first
 * (synchronously) and consumers may scale or cancel; the adjusted amount is then
 * applied, levels resolve against the program's Leveling curve, and each grant that
 * levels fires one {@link AbilityLevelUpEvent} covering the whole jump.
 *
 * <h2>Re-entrancy</h2>
 * A grant can land back here from inside its own {@link AbilityLevelUpEvent} — an archetype whose
 * mastery level-up pays its family abilities is the usual route. Callers already holding a
 * {@link CommandBuffer} (i.e. anything running inside a system) must pass it, or that nested grant
 * dies with "Store is currently processing!". See
 * {@link #grantExperience(Store, CommandBuffer, Ref, String, int)}.
 */
public final class AbilityProgression
{
    private AbilityProgression() {}

    /**
     * Grants experience to the ability in {@code slot}. XP at max level is discarded
     * (the event still does not fire for capped abilities — there is nothing to apply).
     *
     * <p>For callers outside a system (commands, quest rewards, plugin API). Inside a system, use
     * the {@link CommandBuffer} overload.
     *
     * @return levels gained (0 = applied without levelling, or rejected/cancelled).
     */
    public static int grantExperience(Store<EntityStore> store, Ref<EntityStore> entity, String abilityId, int amount) {
        return grantExperience(store, null, entity, abilityId, amount);
    }

    /**
     * Same grant, dispatching its events through {@code cmd} when one is supplied.
     *
     * <p>Both paths dispatch <b>synchronously</b>, so the scale/cancel contract on
     * {@link AbilityExperienceEvent} holds identically either way. The difference is who drains the
     * resulting commands: {@code Store.invoke} drains a buffer of its own on the way out, and that
     * drain writes straight to a store the enclosing {@code invoke} is still holding — hence the
     * crash when a grant re-enters from inside a system. {@code CommandBuffer.invoke} instead forks
     * the caller's buffer and merges back into it, so the nested commands ride out on the single
     * drain the outermost dispatch already performs.
     *
     * @param cmd the buffer of the enclosing system, or {@code null} when not inside one
     * @return levels gained (0 = applied without levelling, or rejected/cancelled).
     */
    public static int grantExperience(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> cmd,
                                      Ref<EntityStore> entity, String abilityId, int amount)
    {
        if (amount <= 0) return 0;
        int slot = AbilityBooks.slotOf(store, entity, abilityId);
        if (slot < 0) return 0;
        AbilityProgram program = AbilityBooks.program(store, entity, slot, AbilityDefinitions.generation());
        if (program == null) return 0;
        int oldLevel = AbilityBooks.level(store, entity, abilityId, program);
        if (oldLevel >= program.maxLevel) return 0;
        AbilityExperienceEvent event = new AbilityExperienceEvent(slot, abilityId, amount);
        if (cmd != null) cmd.invoke(entity, event);
        else store.invoke(entity, event);
        if (event.isCancelled() || event.amount() <= 0) return 0;
        int xp = AbilityBooks.experienceOf(store, entity, abilityId) + event.amount();
        int level = oldLevel;
        while (level < program.maxLevel)
        {
            int needed = xpForNextLevel(program, level);
            if (xp < needed) break;
            xp -= needed;
            level++;
        }
        if (level >= program.maxLevel) xp = 0; // Residual XP beyond the cap is discarded, not banked.
        AbilityBooks.setExperience(store, cmd, entity, abilityId, xp);
        if (level != oldLevel)
        {
            AbilityBooks.setLevel(store, cmd, entity, abilityId, level);
            AbilityLevelUpEvent levelUp = new AbilityLevelUpEvent(abilityId, slot, oldLevel, level);
            if (cmd != null) cmd.invoke(entity, levelUp);
            else store.invoke(entity, levelUp);
            // The ability's own authored Leveling.OnLevelUp blocks, after the event so listeners
            // (and the OnLevelUp trigger door) have already seen the gain. Run HERE rather than
            // off the event because this is the one funnel every level gain passes through, and
            // it already holds the caller's buffer — see AbilityHooks on why that matters.
            AbilityHooks.runLevelUp(store, cmd, entity, program, oldLevel, level, slot);
        }
        return level - oldLevel;
    }

    /**
     * Adds {@code levels} levels outright, bypassing the XP curve — a skill-tree node or a quest
     * reward that hands the player mastery rather than progress toward it. Clamped to the program's
     * {@code maxLevel}; a grant that lands on the cap discards the banked XP the way an XP grant
     * does, since there is nothing left to spend it on.
     *
     * <p>Goes through the same level-up contract as {@link #grantExperience}: one
     * {@link AbilityLevelUpEvent} covering the whole jump, then the ability's authored
     * {@code Leveling.OnLevelUp} blocks. {@link AbilityExperienceEvent} does NOT fire — no experience
     * changed hands, so an XP-scaling listener has nothing to scale.
     *
     * @param cmd the buffer of the enclosing system, or {@code null} when not inside one
     * @return levels actually gained (0 = already capped, or nothing to give).
     */
    public static int grantLevels(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> cmd,
                                  Ref<EntityStore> entity, String abilityId, int levels)
    {
        if (levels <= 0) return 0;
        int current = currentLevel(store, entity, abilityId);
        return current < 0 ? 0 : setLevel(store, cmd, entity, abilityId, current + levels);
    }

    /**
     * Raises the slot to {@code targetLevel}, or leaves it alone when it is already there or past it.
     * Never demotes — a node bought a second time, or a tree re-swept on rejoin, must not claw back
     * levels earned since.
     *
     * @return levels gained (0 = no move).
     */
    public static int setLevel(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> cmd,
                               Ref<EntityStore> entity, String abilityId, int targetLevel)
    {
        int oldLevel = currentLevel(store, entity, abilityId);
        if (oldLevel < 0) return 0;

        int slot = AbilityBooks.slotOf(store, entity, abilityId);
        AbilityProgram program = AbilityBooks.program(store, entity, slot, AbilityDefinitions.generation());
        int level = Math.min(targetLevel, program.maxLevel);
        if (level <= oldLevel) return 0;

        AbilityBooks.setLevel(store, cmd, entity, abilityId, level);
        if (level >= program.maxLevel) AbilityBooks.setExperience(store, cmd, entity, abilityId, 0);

        AbilityLevelUpEvent levelUp = new AbilityLevelUpEvent(abilityId, slot, oldLevel, level);
        if (cmd != null) cmd.invoke(entity, levelUp);
        else store.invoke(entity, levelUp);
        AbilityHooks.runLevelUp(store, cmd, entity, program, oldLevel, level, slot);
        return level - oldLevel;
    }

    /** The slot's level, or -1 when the slot is empty, has no program, or already sits at its cap. */
    private static int currentLevel(Store<EntityStore> store, Ref<EntityStore> entity, String abilityId)
    {
        int slot = AbilityBooks.slotOf(store, entity, abilityId);
        if (slot < 0) return -1;
        AbilityProgram program = AbilityBooks.program(store, entity, slot, AbilityDefinitions.generation());
        if (program == null) return -1;

        int level = AbilityBooks.level(store, entity, abilityId, program);
        return level >= program.maxLevel ? -1 : level;
    }

    /** XP required to advance FROM {@code level} to the next (the Leveling curve, min 1). */
    public static int xpForNextLevel(AbilityProgram program, int level) {
        return Math.max(1, Math.round(program.xpToNext.get(level)));
    }
}
