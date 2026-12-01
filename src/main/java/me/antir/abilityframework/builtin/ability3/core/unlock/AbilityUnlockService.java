package me.antir.abilityframework.builtin.ability3.core.unlock;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityExperience;
import me.antir.abilityframework.builtin.ability3.component.book.AbilitySlots;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityStates;
import me.antir.abilityframework.builtin.ability3.component.AbilityUnlocks;
import me.antir.abilityframework.builtin.ability3.component.resource.PendingComponents;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityUnlockEvent;

import java.util.Iterator;
import java.util.List;

/**
 * The unlock layer's evaluator: it reads the per-entity requirements ({@link AbilityUnlocks}),
 * checks them, and on success writes the one-shot flags on {@code AbilityStates} — abilities only
 * ever READ those flags. One-shot: a satisfied requirement is drained and never re-checked; an
 * empty component means the entity has nothing left to poll.
 *
 * <p>An ability is its own default state (index 0). The default state's gate = the ability-level
 * {@code Unlock} (merged at compile); other states gate their own. Learn always adds the ability
 * to the book; an unmet default-state gate just leaves it locked (FLAG_STATE_LOCKED, not castable).
 */
public final class AbilityUnlockService
{
    private AbilityUnlockService()
    {
    }

    /**
     * The learn entry point (called by {@code AbilityApi.learn}): always learns the ability, then
     * evaluates its gated states once — met/no-req states get their flag set, the rest become
     * pending entries on the AbilityUnlock component.
     *
     * @return the book slot it landed in, or -1 if it was already learned. The slot (rather than a
     *     bare boolean) so the caller can run the ability's {@code OnLearn} hook against it without
     *     re-resolving a book that may still be a pending component-buffer add.
     */
    public static int seedOnLearn(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                  Ref<EntityStore> entity, String abilityId, int level)
    {
        AbilitySlots slots = ensureSlots(store, commandBuffer, entity);
        int slot = slots.learn(abilityId);
        if (slot < 0) return -1; // already learned
        if (level > AbilityExperience.DEFAULT_LEVEL)
            AbilityBooks.setLevel(store, commandBuffer, entity, abilityId, level);
        seedSlot(store, commandBuffer, entity, slot, abilityId, AbilityDefinitions.get(abilityId));
        return slot;
    }

    /**
     * Opens every gated state of an ALREADY-LEARNED ability outright, requirements unchecked, and
     * drains its pending entries so the poll never re-locks it. The escape hatch for grants that are
     * AUTHORED rather than earned — an NPC role kit (an NPC has no technique levels or prerequisite
     * abilities to satisfy a player-progression gate with) or an operator command.
     *
     * <p>Deliberately silent: no {@link AbilityUnlockEvent}, no player notification. This is not the
     * entity meeting the requirement, it is the requirement being waived, and the reactive layer
     * (quest hooks, unlock toasts) should not read it as progress.
     *
     * @return false when the ability isn't in the book (nothing to unlock).
     */
    public static boolean forceUnlock(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                      Ref<EntityStore> entity, String abilityId)
    {
        AbilitySlots slots = ensureSlots(store, commandBuffer, entity);
        int slot = slots.slotOf(abilityId);
        if (slot < 0) return false;

        AbilityProgram program = slots.programs().program(slots.ids(),
            AbilityBooks.modifiers(store, entity), slot, AbilityDefinitions.generation());
        if (program != null)
        {
            AbilityStates states = ensureStates(store, commandBuffer, entity);
            int mask = program.stateRequirementMask;
            for (int i = 0; mask >>> i != 0; i++)
                if ((mask & 1 << i) != 0) states.setStateUnlocked(abilityId, i);
        }

        AbilityUnlocks unlocks = getUnlocks(store, commandBuffer, entity);
        if (unlocks != null) unlocks.removeAbility(abilityId);
        return true;
    }

    /** Rebuilds the transient requirements component for every learned ability (call after load). */
    public static void reseed(Store<EntityStore> store, Ref<EntityStore> entity)
    {
        int generation = AbilityDefinitions.generation();
        int count = AbilityBooks.slotCount(store, entity);
        for (int slot = 0; slot < count; slot++)
            seedSlot(store, null, entity, slot, AbilityBooks.abilityId(store, entity, slot),
                AbilityBooks.program(store, entity, slot, generation));
    }

    /** Evaluates a slot's gated states once: set the flag for met states, seed pending for the rest. */
    private static void seedSlot(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity,
                                 int slot, String abilityId, AbilityProgram program)
    {
        if (program == null) return;
        // No early-out on an empty requirement mask: a content update that REMOVES a gate must
        // still fall through so the stale pending entries drop and refreshCurrentStateLock clears
        // a FLAG_STATE_LOCKED persisted while the gate existed.
        AbilityUnlocks existing = getUnlocks(store, commandBuffer, entity);
        if (existing != null) existing.removeAbility(abilityId); // idempotent re-seed

        int pendingMask = program.stateRequirementMask & ~AbilityBooks.stateUnlockedMask(store, entity, abilityId);
        if (pendingMask != 0)
        {
            UnlockContext ctx = new UnlockContext();
            ctx.begin(store, commandBuffer, entity, abilityId, AbilityBooks.level(store, entity, abilityId, program));
            AbilityUnlocks unlocks = null;
            for (int i = 0; i < program.stateUnlock.length; i++)
            {
                if ((pendingMask & 1 << i) == 0) continue;
                UnlockRequirement[] reqs = program.stateUnlock[i];
                if (allMet(reqs, ctx))
                {
                    ensureStates(store, commandBuffer, entity).setStateUnlocked(abilityId, i);
                }
                else
                {
                    if (unlocks == null) unlocks = ensureUnlocks(store, commandBuffer, entity);
                    unlocks.add(abilityId, i, reqs);
                }
            }
        }
        // No lock-bit refresh: "is the current state usable" is computed at the point of asking
        // now (AbilityBooks.isCastable), so seeding has nothing left to keep in step.
    }

    /**
     * Checks every pending requirement; on satisfaction sets the AbilityStates flag, refreshes the
     * lock, fires {@link AbilityUnlockEvent} + notifies on a base-state (ability) unlock, and drains
     * the entry. Loops until stable so a fresh unlock satisfies anything chained on it. @return true
     * if anything unlocked.
     *
     * <p>Anything running INSIDE a system must pass its {@code CommandBuffer}, not the store:
     * {@link AbilityUnlockEvent} handlers write components, and {@code Store.invoke} opens and
     * consumes a buffer of its own — which throws {@code Store is currently processing!} the moment
     * one of them queues a write. The buffer's {@code invoke} reuses the tick's live buffer instead.
     *
     * @param accessor the enclosing system's command buffer, or the store when outside one
     */
    public static boolean check(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity)
    {
        AbilityUnlocks unlocks = accessor.getComponent(entity, AbilityUnlocks.getComponentType());
        if (unlocks == null || unlocks.isEmpty()) return false;
        AbilitySlots slots = AbilityBooks.slots(accessor, entity);
        if (slots == null) return false;

        int generation = AbilityDefinitions.generation();
        UnlockContext ctx = new UnlockContext();
        List<AbilityUnlocks.Pending> list = unlocks.pending();
        boolean anyUnlocked = false;
        boolean changed = true;
        int guard = 0;
        while (changed && guard++ <= list.size() + 1)
        {
            changed = false;
            for (Iterator<AbilityUnlocks.Pending> it = list.iterator(); it.hasNext(); )
            {
                AbilityUnlocks.Pending entry = it.next();
                int slot = slots.slotOf(entry.abilityId);
                if (slot < 0) // unlearned out from under us
                {
                    it.remove();
                    continue;
                }
                ctx.begin(accessor, entity, entry.abilityId, AbilityBooks.level(accessor, entity, entry.abilityId));
                if (!allMet(entry.requirements, ctx)) continue;

                boolean baseState = entry.stateIndex == 0;
                if (baseState)
                {
                    AbilityUnlockEvent event = new AbilityUnlockEvent(entry.abilityId,
                        AbilityBooks.level(accessor, entity, entry.abilityId));
                    accessor.invoke(entity, event);
                    if (event.isCancelled()) continue; // vetoed — retry next check
                }
                // The accessor here is the tick's buffer inside a system and the store outside one
                // (see the javadoc); attaching the states component needs whichever it actually is.
                ensureStates(accessor, entity).setStateUnlocked(entry.abilityId, entry.stateIndex);
                AbilityProgram program = slots.programs().program(slots.ids(),
                    AbilityBooks.modifiers(accessor, entity), slot, generation);
                if (baseState) notifyPlayer(accessor, entity,"Unlocked ability: " + entry.abilityId);
                else if (program != null && program.hasMoves() && entry.stateIndex >= program.moveUnlockBase
                        && entry.stateIndex - program.moveUnlockBase < program.moves.length)
                    notifyPlayer(accessor, entity,"Unlocked " + entry.abilityId + " move: " + program.moves[entry.stateIndex - program.moveUnlockBase].name);
                it.remove();
                anyUnlocked = true;
                changed = true;
            }
        }
        return anyUnlocked;
    }

    /** Whether an ability is currently unlocked and usable for the entity (learned and not locked). */
    public static boolean isUnlocked(Store<EntityStore> store, Ref<EntityStore> entity, String abilityId)
    {
        if (!AbilityBooks.knows(store, entity, abilityId)) return false;
        AbilityProgram program = AbilityDefinitions.programFor(store, entity, abilityId);
        AbilityStates states = AbilityBooks.states(store, entity);
        return states == null || states.isCurrentStateUsable(abilityId, program);
    }

    private static boolean allMet(UnlockRequirement[] requirements, UnlockContext ctx)
    {
        for (UnlockRequirement requirement : requirements)
            if (!requirement.isMet(ctx)) return false;
        return true;
    }

    private static void notifyPlayer(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity, String message)
    {
        PlayerRef player = accessor.getComponent(entity, PlayerRef.getComponentType());
        if (player != null) player.sendMessage(Message.raw(message));
    }

    // The buffer forms are pending-safe (AbilityBooks attaches through PendingComponents), which
    // matters here because two learns — or two unlocks — can land on one buffer and the buffer's
    // own getComponent never sees its pending adds. The store forms are the out-of-tick path.
    private static AbilitySlots ensureSlots(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity)
    {
        return commandBuffer != null
            ? AbilityBooks.ensureSlots(commandBuffer, entity) : AbilityBooks.ensureSlots(store, entity);
    }

    private static AbilityStates ensureStates(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity)
    {
        return commandBuffer != null
            ? AbilityBooks.ensureStates(commandBuffer, entity) : AbilityBooks.ensureStates(store, entity);
    }

    /** Accessor-shaped twin for {@link #check}, which is handed either a buffer or a store. */
    private static AbilityStates ensureStates(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity)
    {
        return accessor instanceof CommandBuffer<EntityStore> buffer
            ? AbilityBooks.ensureStates(buffer, entity)
            : AbilityBooks.ensureStates((Store<EntityStore>) accessor, entity);
    }

    private static AbilityUnlocks getUnlocks(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity)
    {
        return commandBuffer != null
            ? commandBuffer.getComponent(entity, AbilityUnlocks.getComponentType())
            : store.getComponent(entity, AbilityUnlocks.getComponentType());
    }

    private static AbilityUnlocks ensureUnlocks(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity)
    {
        if (commandBuffer != null)
            return PendingComponents.ensure(commandBuffer.getStore(), commandBuffer, entity, AbilityUnlocks.getComponentType());
        return store.ensureAndGetComponent(entity, AbilityUnlocks.getComponentType());
    }
}
