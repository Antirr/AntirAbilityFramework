package me.antir.abilityframework.builtin.ability3.core;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.ExactArchetypeQuery;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContextPool;

import javax.annotation.Nullable;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Runs an ability's LIFECYCLE action blocks — {@code OnLearn}, {@code OnUnlearn},
 * {@code Leveling.OnLevelUp} — on the holder, called inline by whoever performs the act
 * ({@code AbilityApi.learn}/{@code unlearn}, {@code AbilityProgression.grantExperience}).
 * These are not casts: no cooldown or cost gate, no timeline, no lane, no targets. The
 * context is built straight from the holder + the program that compiled the list, so
 * {@code level}-scaled numbers and {@code @Param} references resolve exactly as mid-cast.
 *
 * <p>{@code fromTrigger} is set, so damage a hook deals is marked trigger-damage and cannot
 * chain another trigger — a level-up ceremony must not read as the learner attacking.
 *
 * <p><b>The command buffer.</b> Hook actions write through one, and the caller has one only
 * when it is running inside a system. Outside a system there is none to pass, so the hook
 * BORROWS one for the length of its run (see {@link #withBuffer}) rather than being skipped
 * or deferred a tick — a learn from a command must fire its OnLearn as surely as a learn from
 * an interaction.
 *
 * <p>The list MUST come from the program passed alongside it (its instruction range is that
 * program's), never one re-looked-up by id after a hot reload.
 */
public final class AbilityHooks
{
    private AbilityHooks() {}

    /**
     * Runs {@code body} with a usable command buffer: the caller's when it has one, else one
     * borrowed from the store for the duration.
     *
     * <p>The borrow rides {@code forEachChunk} with an EXACT-archetype query, which the store
     * resolves through a single map lookup to the holder's own chunk — one callback, no scan —
     * and which consumes the buffer on the way out. The store is locked against writes while it
     * runs, which is exactly the discipline hook actions already follow.
     *
     * <p>Borrowing is legal only OUTSIDE a system (the consume would otherwise hit a store the
     * enclosing pass still holds). That is the same rule callers already owe {@code AbilityApi}:
     * inside a system, pass your buffer.
     */
    private static void withBuffer(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer,
                                   Ref<EntityStore> holder, Consumer<CommandBuffer<EntityStore>> body)
    {
        if (commandBuffer != null)
        {
            body.accept(commandBuffer);
            return;
        }
        // Typed explicitly: forEachChunk is overloaded on BiConsumer/BiPredicate and a bare
        // lambda is ambiguous between them.
        BiConsumer<ArchetypeChunk<EntityStore>, CommandBuffer<EntityStore>> borrow =
            (chunk, borrowed) -> body.accept(borrowed);
        store.forEachChunk(new ExactArchetypeQuery<>(store.getArchetype(holder)), borrow);
    }

    /**
     * Runs one hook block. Silent no-op when there is nothing to run (the common case — most
     * abilities declare no hooks), so callers can invoke it unconditionally.
     *
     * @param commandBuffer the enclosing system's buffer, or {@code null} when not inside one
     * @param slot the holder's ability slot, or -1 when it no longer has one
     * @param level the level to run at (the gained level for a level-up hook)
     */
    public static void run(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> holder,
                           AbilityProgram program, ActionList list, int level, int slot)
    {
        if (program == null || list == null || list.isEmpty()) return;
        if (holder == null || !holder.isValid()) return;
        withBuffer(store, commandBuffer, holder, buffer -> runWith(store, buffer, holder, program, list, level, slot));
    }

    /**
     * Runs every {@code Leveling.OnLevelUp} entry matching the levels gained, once per level
     * CROSSED and in ascending order — a 2 → 5 grant fires the level-3, level-4 and level-5
     * gates in turn, so no gated reward is skipped by a large XP award. The whole jump shares
     * one buffer (borrowed once, not once per hook).
     */
    public static void runLevelUp(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> holder,
                                  AbilityProgram program, int oldLevel, int newLevel, int slot)
    {
        if (program == null || program.levelHooks.length == 0) return;
        if (holder == null || !holder.isValid()) return;
        withBuffer(store, commandBuffer, holder, buffer ->
        {
            for (int level = Math.max(1, oldLevel + 1); level <= newLevel; level++)
            {
                for (AbilityProgram.LevelHook hook : program.levelHooks)
                {
                    if (!hook.matches(level)) continue;
                    runWith(store, buffer, holder, program, hook.actions, level, slot);
                    // A hook can unlearn the ability out from under the rest of the jump (or kill
                    // the holder); stop rather than run the remaining levels on a stale slot.
                    if (!holder.isValid()) return;
                }
            }
        });
    }

    /** The actual run, once a buffer is in hand. */
    private static void runWith(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> holder,
                                AbilityProgram program, ActionList list, int level, int slot)
    {
        if (list.isEmpty()) return;
        AbilityContextPool pool = store.getResource(AbilityContextPool.getResourceType());
        AbilityContext ctx = pool.acquire();
        ctx.begin(store, commandBuffer, holder, program, Math.max(1, Math.min(level, program.maxLevel)), pool.nextCastId());
        ctx.slot = slot;
        ctx.fromTrigger = true;
        try
        {
            list.run(ctx);
        }
        finally
        {
            pool.release(ctx);
        }
    }
}
