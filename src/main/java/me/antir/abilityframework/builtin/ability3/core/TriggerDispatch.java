package me.antir.abilityframework.builtin.ability3.core;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.component.ComponentAccessor;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.component.AbilityLoadout;
import me.antir.abilityframework.builtin.ability3.core.dispatch.SlotRegistry;
import me.antir.abilityframework.builtin.ability3.core.dispatch.Variants;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.triggers.EventTrigger;
import me.antir.abilityframework.builtin.ability3.core.triggers.Trigger;
import me.antir.abilityframework.builtin.ability3.core.triggers.TriggerFamily;

/**
 * The ONE trigger walk (design doc 7): every trigger source shares the same boilerplate —
 * passive-mask fast-reject, per-slot program/mask/level resolution, the ability-level
 * scope then each move's scope — and this class owns it exactly once. Two entry heights:
 *
 * <ul>
 * <li>{@link #dispatch}: the full match-and-fire loop over the compiled EVENT doors. A
 *     plain event source passes {@code TriggerMatcher.event(payload)} (via
 *     {@code AbilityActivator.fireTrigger}); a STATEFUL source (per-slot edge masks)
 *     passes its own {@link TriggerMatcher} and keeps its bookkeeping in
 *     {@code beginSlot}/{@code endSlot}.</li>
 * <li>{@link #forEachScope}: just the walk, for pollers whose fire decision isn't
 *     per-trigger matching at all (the tick door's pacing).</li>
 * </ul>
 *
 * <p>Every candidate trigger is gated by its variant mask before it matches: the owner's
 * live state bits are computed lazily, at most once per dispatch, so ungated content pays
 * nothing (the same lazy pattern as the press path's {@code resolveMoveAtBind}).
 */
public final class TriggerDispatch
{
    /** Visit every slot when no specific slot is targeted. */
    public static final int ALL_SLOTS = -1;

    private TriggerDispatch() {}

    /**
     * Matches one declared trigger SITE. {@code siteBit} is the site's stable index within
     * the slot — ability-level event doors in declaration order, then each move's
     * {@code eventTriggers} in move order (moves whose doors are all of other kinds still
     * consume indexes) — so a stateful matcher can keep per-site edge bits. Contract: a
     * matcher may be evaluated even after a sibling site already matched (state updates
     * must not assume early exit), and {@code EventTrigger.matches} must stay a pure filter.
     */
    public interface TriggerMatcher
    {
        /** @param move the owning move, or null for an ability-level site */
        boolean matches(EventTrigger<?> trigger, int level, int siteBit, AbilityProgram.Move move);

        /** Per-ability bracket for per-ability state (read the edge mask here). */
        default void beginSlot(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                               String abilityId, AbilityProgram program, int level) {}

        /** Per-ability bracket for per-ability state (write the edge mask back here). */
        default void endSlot(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId) {}

        /**
         * The stateless matcher: each site checks the payload against its own declared
         * payload type and runs its own filter. The payload is whatever the firing system
         * chose for this family (see {@link EventTrigger}); {@link #NONE} is the payload-less
         * case.
         */
        static TriggerMatcher event(Object payload)
        {
            return (trigger, level, siteBit, move) -> trigger.matchesPayload(level, payload);
        }
    }

    /** One scope of {@link #forEachScope}: the ability level ({@code move == null}) or one move. */
    public interface ScopeVisitor
    {
        void scope(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId,
                   int slot, AbilityProgram program, int level, AbilityProgram.Move move);
    }

    /**
     * The TYPED entry, and the one an event source should reach for: the family pins both
     * the bit and the payload type, so handing a family the wrong payload is a compile error
     * rather than a door that never opens. Pass {@code null} for a {@code Void} family.
     *
     * <p>The raw {@code int}/{@link TriggerMatcher} overload below stays for STATEFUL
     * sources, whose fire decision isn't a payload match at all.
     */
    public static <P> void dispatch(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> owner,
                                    TriggerFamily<P> family, P payload,
                                    Ref<EntityStore> seedTarget, String skipAbilityId, int slotFilter)
    {
        dispatch(store, commandBuffer, owner, family.bit(), TriggerMatcher.event(payload),
            seedTarget, skipAbilityId, slotFilter);
    }

    /**
     * The full match-and-fire dispatch: for every learned ability whose program declares
     * {@code triggerBit}, run the matcher over each site whose type bit and variant gate
     * pass and, when any site of a scope matched, fire that scope ONCE through the TRIGGER
     * door — the ability level ACTIVATES the timeline, a move CASTS itself (full
     * gate/cost/cooldown path, OnFail on a failing gate).
     *
     * <p>{@code owner} is the entity whose abilities may fire; it is null-checked here so
     * callers pass a possibly-absent source directly. {@code skipAbilityId}, when set,
     * excludes that ability (OnCastOther must not re-trigger the ability just cast).
     * {@code slotFilter} targets one slot ({@link #ALL_SLOTS} = every slot).
     */
    public static void dispatch(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> owner,
                                int triggerBit, TriggerMatcher matcher,
                                Ref<EntityStore> seedTarget, String skipAbilityId, int slotFilter)
    {
        if (owner == null || !owner.isValid()) return;
        int generation = AbilityDefinitions.generation();
        if ((AbilityBooks.passiveTriggerMask(store, owner, generation) & triggerBit) == 0) return;
        // The owner's live variant bits and loadout, each resolved lazily at most once per dispatch.
        int variantBits = -1;
        AbilityLoadout loadout = null;
        boolean loadoutRead = false;
        int slotCount = AbilityBooks.slotCount(store, owner);
        for (int slot = 0; slot < slotCount; slot++)
        {
            if (slotFilter >= 0 && slot != slotFilter) continue;
            String abilityId = AbilityBooks.abilityId(store, owner, slot);
            if (abilityId == null) continue;
            AbilityProgram program = AbilityBooks.program(store, owner, slot, generation);
            if (program == null || (program.triggerMask & triggerBit) == 0) continue;
            // A sourced lock (domain policy, theft) kills the ability's doors outright. Tested here
            // rather than at activation so a locked passive never runs the matcher first. Computed
            // now rather than read off a cached bit — it needs the program's tags, which is why it
            // sits below the program resolve rather than above it.
            if (AbilityBooks.isLocked(store, owner, abilityId, program)) continue;
            if (skipAbilityId != null && abilityId.equalsIgnoreCase(skipAbilityId)) continue;
            int level = AbilityBooks.level(store, owner, abilityId, program);
            matcher.beginSlot(store, owner, abilityId, program, level);

            EventTrigger<?>[] triggers = program.eventTriggers;
            boolean fire = false;
            for (int i = 0; i < triggers.length; i++)
            {
                EventTrigger<?> trigger = triggers[i];
                if ((trigger.typeBit() & triggerBit) == 0) continue;
                if (trigger.scopeKind() != Trigger.SCOPE_LEARNED)
                {
                    if (!loadoutRead)
                    {
                        loadout = store.getComponent(owner, AbilityLoadout.getComponentType());
                        loadoutRead = true;
                    }
                    if (!trigger.scopeAllows(loadout, slot)) continue;
                }
                if (trigger.variantMask() != 0)
                {
                    if (variantBits < 0) variantBits = Variants.compute(store, owner);
                    if ((variantBits & trigger.variantMask()) != trigger.variantMask()) continue;
                }
                if (matcher.matches(trigger, level, i, null)) fire = true;
            }
            if (fire)
                AbilityActivator.activate(store, commandBuffer, owner, program.id, AbilityActivator.Door.TRIGGER, -1.0f, seedTarget);

            // A move scoped to a state the slot is not in does not exist right now — its EVENT
            // doors go quiet with its input bind, so "which moves does this ability have" has one
            // answer whichever way you ask. Anything that must run in every mode belongs in the
            // ability's top-level Moves, which are shared and always live.
            int stateBit = AbilityBooks.stateBit(store, owner, abilityId, program);

            int siteBase = triggers.length;
            for (AbilityProgram.Move move : program.moves)
            {
                EventTrigger<?>[] moveTriggers = move.eventTriggers;
                if (moveTriggers == null) continue;
                boolean moveFire = false;
                // Gates the FIRE, not the walk: siteBase must advance past an off-state move's
                // triggers all the same, or every site index behind it would shift with the
                // state and the matcher's per-site pacing would be reading another door's slot.
                if ((move.triggerMask & triggerBit) != 0 && AbilityProgram.inState(move, stateBit))
                {
                    for (int i = 0; i < moveTriggers.length; i++)
                    {
                        EventTrigger<?> trigger = moveTriggers[i];
                        if ((trigger.typeBit() & triggerBit) == 0) continue;
                        if (trigger.scopeKind() != Trigger.SCOPE_LEARNED)
                        {
                            if (!loadoutRead)
                            {
                                loadout = store.getComponent(owner, AbilityLoadout.getComponentType());
                                loadoutRead = true;
                            }
                            if (!trigger.scopeAllows(loadout, slot)) continue;
                        }
                        if (trigger.variantMask() != 0)
                        {
                            if (variantBits < 0) variantBits = Variants.compute(store, owner);
                            if ((variantBits & trigger.variantMask()) != trigger.variantMask()) continue;
                        }
                        if (matcher.matches(trigger, level, siteBase + i, move)) moveFire = true;
                    }
                }
                siteBase += moveTriggers.length;
                if (moveFire)
                    AbilityActivator.castMove(store, commandBuffer, owner, program.id, move.index, seedTarget,
                        SlotRegistry.NONE, -1.0f, AbilityActivator.Door.TRIGGER);
            }
            matcher.endSlot(store, owner, abilityId);
        }
    }

    /**
     * The bare walk for stateful POLLERS (the tick door's pacing): the same passive-mask
     * gate and slot/program/level boilerplate as {@link #dispatch}, visiting the ability
     * scope of every gated program and each move whose own mask carries the bit — the fire
     * decision (and any firing) stays entirely in the visitor.
     */
    public static void forEachScope(Store<EntityStore> store, Ref<EntityStore> owner,
                                    int triggerBit, int slotFilter, ScopeVisitor visitor)
    {
        if (owner == null || !owner.isValid()) return;
        int generation = AbilityDefinitions.generation();
        if ((AbilityBooks.passiveTriggerMask(store, owner, generation) & triggerBit) == 0) return;
        int slotCount = AbilityBooks.slotCount(store, owner);
        for (int slot = 0; slot < slotCount; slot++)
        {
            if (slotFilter >= 0 && slot != slotFilter) continue;
            String abilityId = AbilityBooks.abilityId(store, owner, slot);
            if (abilityId == null) continue;
            AbilityProgram program = AbilityBooks.program(store, owner, slot, generation);
            if (program == null || (program.triggerMask & triggerBit) == 0) continue;
            int level = AbilityBooks.level(store, owner, abilityId, program);
            visitor.scope(store, owner, abilityId, slot, program, level, null);
            // Same state gate as dispatch: an off-state move's TICK door stops being paced too,
            // so a mode's upkeep pulse dies with the mode instead of billing for a stance the
            // caster left.
            int stateBit = AbilityBooks.stateBit(store, owner, abilityId, program);
            for (AbilityProgram.Move move : program.moves)
            {
                if ((move.triggerMask & triggerBit) != 0 && AbilityProgram.inState(move, stateBit))
                    visitor.scope(store, owner, abilityId, slot, program, level, move);
            }
        }
    }
}
