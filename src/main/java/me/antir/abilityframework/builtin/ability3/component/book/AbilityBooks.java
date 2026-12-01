package me.antir.abilityframework.builtin.ability3.component.book;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.resource.PendingComponents;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.data.Tags;

import java.util.List;

/**
 * THE way to read and write an entity's ability book — the one place that knows the book is
 * several independent components rather than one.
 *
 * <p>Each component ({@link AbilitySlots}, {@link AbilityExperience}, {@link AbilityStates},
 * {@link AbilityToggles}, …) stands alone and may simply be absent: an NPC that has never levelled
 * anything carries no {@link AbilityExperience}, and an entity that has never switched an ability
 * off carries no {@link AbilityToggles}. Every accessor here folds that absence into the resting
 * value, so a caller never null-checks four components to answer one question.
 *
 * <p>Reads take a {@link ComponentAccessor} ({@code Store} or {@code CommandBuffer} both satisfy
 * it), so the same call works inside a system tick and outside one. Writes take a
 * {@link CommandBuffer}, because they may have to ATTACH a component that is not there yet —
 * {@code store.putComponent} is illegal inside a tick.
 */
public final class AbilityBooks
{
    private AbilityBooks() {}

    private static final String[] NO_MODIFIERS = new String[0];

    // ======================== resolution ========================

    public static AbilitySlots slots(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref) {
        return access.getComponent(ref, AbilitySlots.getComponentType());
    }

    public static AbilityExperience experience(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref) {
        return access.getComponent(ref, AbilityExperience.getComponentType());
    }

    public static AbilityStates states(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref) {
        return access.getComponent(ref, AbilityStates.getComponentType());
    }

    public static AbilityToggles toggles(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref) {
        return access.getComponent(ref, AbilityToggles.getComponentType());
    }

    public static AbilityCooldowns cooldowns(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref) {
        return access.getComponent(ref, AbilityCooldowns.getComponentType());
    }

    public static AbilityModifiers modifiers(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref) {
        return access.getComponent(ref, AbilityModifiers.getComponentType());
    }

    public static AbilityLocks locks(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref) {
        return access.getComponent(ref, AbilityLocks.getComponentType());
    }

    // ======================== identity ========================

    /** How many abilities the entity knows; 0 when it carries no slot table. */
    public static int slotCount(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref)
    {
        AbilitySlots slots = slots(access, ref);
        return slots != null ? slots.count() : 0;
    }

    /** The ability in a presentation slot, or null when out of range. */
    public static String abilityId(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, int slot)
    {
        AbilitySlots slots = slots(access, ref);
        return slots != null && slot >= 0 && slot < slots.count() ? slots.abilityId(slot) : null;
    }

    /** The ability's presentation slot, or -1 when not learned. */
    public static int slotOf(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId)
    {
        AbilitySlots slots = slots(access, ref);
        return slots != null ? slots.slotOf(abilityId) : -1;
    }

    public static boolean knows(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId)
    {
        AbilitySlots slots = slots(access, ref);
        return slots != null && slots.knows(abilityId);
    }

    // ======================== progression ========================

    /** The ability's level; {@link AbilityExperience#DEFAULT_LEVEL} when nothing is recorded. */
    public static int level(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId)
    {
        AbilityExperience progress = experience(access, ref);
        return progress != null ? progress.level(abilityId) : AbilityExperience.DEFAULT_LEVEL;
    }

    /** The ability's level, clamped to what its program actually supports. */
    public static int level(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                            String abilityId, AbilityProgram program)
    {
        int level = level(access, ref, abilityId);
        return program != null ? Math.min(level, program.maxLevel) : level;
    }

    public static int experienceOf(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId)
    {
        AbilityExperience progress = experience(access, ref);
        return progress != null ? progress.experience(abilityId) : 0;
    }

    public static void setLevel(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref, String abilityId, int level)
    {
        ensureExperience(commandBuffer, ref).setLevel(abilityId, level);
    }

    public static void setExperience(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref, String abilityId, int xp)
    {
        ensureExperience(commandBuffer, ref).setExperience(abilityId, xp);
    }

    // ======================== states ========================

    /** The ability's current state, or the program's default when nothing is recorded. */
    public static String state(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                               String abilityId, String defaultState)
    {
        AbilityStates states = states(access, ref);
        return states != null ? states.state(abilityId, defaultState) : defaultState;
    }

    public static int stateBit(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                               String abilityId, AbilityProgram program)
    {
        AbilityStates states = states(access, ref);
        return states != null ? states.stateBit(abilityId, program) : 0;
    }

    public static boolean isStateUsable(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                        String abilityId, int stateIndex, AbilityProgram program)
    {
        AbilityStates states = states(access, ref);
        // With no state component nothing has been unlocked, so only ungated states are usable.
        return states != null
            ? states.isStateUsable(abilityId, stateIndex, program)
            : program == null || (program.stateRequirementMask & 1 << stateIndex) == 0;
    }

    /**
     * Whether the state the ability is currently IN is usable — the computed replacement for the
     * old cached {@code FLAG_STATE_LOCKED} bit, which a UI reads to grey an entry.
     *
     * <p>With no state component nothing has ever been UNLOCKED, so the ability sits in its
     * program's default state and that state is usable only if it is UNGATED — the same
     * conservative fallback {@link #isStateUsable} makes, and for the same reason. Bit 0 of
     * {@code stateRequirementMask} carries the ability-level {@code Unlock} (for a stateless
     * ability it is the ONLY bit), so a permissive fallback here handed every gated ability
     * out for free: the component is attached lazily by {@code AbilityUnlockService.seedSlot},
     * and only when some gate is MET, so a character who has met nothing has no component at
     * all and every gate it should have been carrying reads as absent.
     */
    public static boolean isCurrentStateUsable(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                               String abilityId, AbilityProgram program)
    {
        AbilityStates states = states(access, ref);
        return states != null
            ? states.isCurrentStateUsable(abilityId, program)
            : program == null || (program.stateRequirementMask & 1) == 0;
    }

    public static void setState(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                                String abilityId, String state)
    {
        ensureStates(commandBuffer, ref).setState(abilityId, state);
    }

    public static void setStateUnlocked(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                                        String abilityId, int stateIndex)
    {
        ensureStates(commandBuffer, ref).setStateUnlocked(abilityId, stateIndex);
    }

    /** The raw per-state unlocked bitmask (bit i = state i unlocked); 0 when nothing is recorded. */
    public static int stateUnlockedMask(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId)
    {
        AbilityStates states = states(access, ref);
        return states != null ? states.stateUnlockedMask(abilityId) : 0;
    }

    // ======================== the castability gate ========================

    /** The player's own switch; true when no toggle component records it as off. */
    public static boolean isEnabled(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId)
    {
        AbilityToggles toggles = toggles(access, ref);
        return toggles == null || toggles.isEnabled(abilityId);
    }

    public static void setEnabled(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                                  String abilityId, boolean value)
    {
        // Switching something ON when nothing was ever off need not attach the component.
        if (value)
        {
            AbilityToggles toggles = toggles(commandBuffer, ref);
            if (toggles != null) toggles.setEnabled(abilityId, true);
            return;
        }
        ensureToggles(commandBuffer, ref).setEnabled(abilityId, false);
    }

    /** Whether a sourced lock — a domain policy, a stolen-ability lockout — currently gates the ability. */
    public static boolean isLocked(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                   String abilityId, AbilityProgram program)
    {
        AbilityLocks locks = locks(access, ref);
        return locks != null && locks.isLocked(abilityId, program);
    }

    /** The sources gating the ability right now, for a tooltip; empty when unlocked. */
    public static List<String> lockSourcesFor(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                              String abilityId, AbilityProgram program)
    {
        AbilityLocks locks = locks(access, ref);
        return locks != null ? locks.lockSourcesFor(abilityId, program) : List.of();
    }

    /**
     * Whether the ability may cast, start or trigger: switched on by the player, its current state
     * usable, and no external source gating it. All three preserve the ability (and any loadout
     * references) — the removal-free alternatives to unlearning.
     *
     * <p>The two lock bits this replaces were cached on the book's {@code enabled[]} column and had
     * to be refreshed eagerly by whoever changed a state or a grant. Both are computed from their
     * sources now ({@link AbilityStates#isCurrentStateUsable}, {@link AbilityLocks#isLocked}), so
     * neither can go stale and no writer has a refresh pass left to forget.
     *
     * <p>Deliberately NOT a navigation gate: a locked ability may still be highlighted, so a lock
     * can never strand the cursor on the entry before it.
     */
    public static boolean isCastable(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                     String abilityId, AbilityProgram program)
    {
        return isEnabled(access, ref, abilityId)
            && isCurrentStateUsable(access, ref, abilityId, program)
            && !isLocked(access, ref, abilityId, program);
    }

    // ======================== locks ========================

    /** Adds (or refreshes) a sourced lock; one grant per source key. */
    public static void addLock(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                               String source, Tags onlyTags, String[] onlyIds, Tags unlessTags)
    {
        ensureLocks(commandBuffer, ref).addLock(source, onlyTags, onlyIds, unlessTags);
    }

    /** Lifts one source's lock. No lock component ⇒ nothing was gated. */
    public static boolean removeLock(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref, String source)
    {
        AbilityLocks locks = locks(commandBuffer, ref);
        return locks != null && locks.removeLock(source);
    }

    public static boolean hasLocks(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref)
    {
        AbilityLocks locks = locks(access, ref);
        return locks != null && locks.hasLocks();
    }

    // ======================== cooldowns ========================
    //
    // Reads answer "not on cooldown" when the component is absent, which is the correct resting
    // state: an entity that has never spent a charge has nothing recovering. Writes attach it.

    /** Whether a charge is in hand. Call {@link #refillCharges} first. */
    public static boolean hasCharge(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                    String abilityId, int maxCharges)
    {
        AbilityCooldowns cooldowns = cooldowns(access, ref);
        return cooldowns == null || cooldowns.hasCharge(abilityId, maxCharges);
    }

    public static void refillCharges(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                     String abilityId, long currentTick, long cooldownTicks, int tps)
    {
        AbilityCooldowns cooldowns = cooldowns(access, ref);
        if (cooldowns != null) cooldowns.refillCharges(abilityId, currentTick, cooldownTicks, tps);
    }

    public static boolean spendGateClosed(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                          String abilityId, long currentTick)
    {
        AbilityCooldowns cooldowns = cooldowns(access, ref);
        return cooldowns != null && cooldowns.spendGateClosed(abilityId, currentTick);
    }

    public static void restoreAfterLoad(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                        String abilityId, boolean persistent, long currentTick, int tps)
    {
        AbilityCooldowns cooldowns = cooldowns(access, ref);
        if (cooldowns != null) cooldowns.restoreAfterLoad(abilityId, persistent, currentTick, tps);
    }

    public static void consumeCharge(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                                     String abilityId, long currentTick, long cooldownTicks, int tps, long betweenTicks)
    {
        ensureCooldowns(commandBuffer, ref).consumeCharge(abilityId, currentTick, cooldownTicks, tps, betweenTicks);
    }

    /** Whether the move is castable now; true when nothing has ever been spent on it. */
    public static boolean isMoveReady(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                      String abilityId, int moveIndex, long currentTick,
                                      long definedCooldownTicks, int definedMaxCharges)
    {
        AbilityCooldowns cooldowns = cooldowns(access, ref);
        return cooldowns == null
            || cooldowns.isMoveReady(abilityId, moveIndex, currentTick, definedCooldownTicks, definedMaxCharges);
    }

    public static void consumeMoveCharge(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                                         String abilityId, int moveIndex, int moveCount, long currentTick,
                                         long cooldownTicks, long betweenTicks)
    {
        ensureCooldowns(commandBuffer, ref)
            .consumeMoveCharge(abilityId, moveIndex, moveCount, currentTick, cooldownTicks, betweenTicks);
    }

    /** The shared charge bank; 0 when nothing has been banked. */
    public static float chargeBank(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                   long currentTick, int tps, float decayPerSecond, float holdSeconds)
    {
        AbilityCooldowns cooldowns = cooldowns(access, ref);
        return cooldowns != null ? cooldowns.chargeBank(currentTick, tps, decayPerSecond, holdSeconds) : 0.0f;
    }

    public static void setChargeBank(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                                     float fraction, long currentTick)
    {
        ensureCooldowns(commandBuffer, ref).setChargeBank(fraction, currentTick);
    }

    // ======================== programs ========================
    //
    // The resolved program is a join of two components: the id table says WHICH abilities, the
    // modifier ledger says which VARIANT of each. The cache lives on the slot table (it is indexed
    // by slot), and the ledger is passed in — usually null, because most entities have no grants
    // and every one of their abilities resolves to its base program.
    //
    // This costs one extra component lookup versus the old single field hop off the book. That is
    // an array index into the entity's archetype, taken once per dispatch rather than per slot, and
    // it buys the ledger the right to be absent — which is the common case by a wide margin.

    /**
     * The program the slot actually runs — the entity's modifier VARIANT when granted modifiers
     * target the ability, otherwise the base. Null when the ability has no definition, the slot is
     * out of range, or the entity knows no abilities at all.
     */
    public static AbilityProgram program(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                         int slot, int definitionsGeneration)
    {
        AbilitySlots slots = slots(access, ref);
        if (slots == null) return null;
        return slots.programs().program(slots.ids(), modifiers(access, ref), slot, definitionsGeneration);
    }

    /** The program for an ability by id, or null when it is not learned or has no definition. */
    public static AbilityProgram programOf(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                           String abilityId, int definitionsGeneration)
    {
        AbilitySlots slots = slots(access, ref);
        if (slots == null) return null;
        int slot = slots.slotOf(abilityId);
        return slot >= 0 ? program(access, ref, slot, definitionsGeneration) : null;
    }

    /** One-int gate for trigger event systems; 0 when the entity knows nothing. */
    public static int passiveTriggerMask(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                         int definitionsGeneration)
    {
        AbilitySlots slots = slots(access, ref);
        if (slots == null) return 0;
        return slots.programs().passiveTriggerMask(slots.ids(), modifiers(access, ref), definitionsGeneration);
    }

    /** One-int gate for the ExperienceSystems; 0 when the entity knows nothing. */
    public static int xpSourceMask(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                   int definitionsGeneration)
    {
        AbilitySlots slots = slots(access, ref);
        if (slots == null) return 0;
        return slots.programs().xpSourceMask(slots.ids(), modifiers(access, ref), definitionsGeneration);
    }

    // ======================== modifiers ========================
    //
    // Reads answer "nothing granted" when the ledger is absent, which is the resting state — every
    // ability runs its base program. Writes attach it.

    /** The distinct ACTIVE modifier ids; empty when nothing has been granted. */
    public static String[] modifierIds(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref)
    {
        AbilityModifiers modifiers = modifiers(access, ref);
        return modifiers != null ? modifiers.modifiers() : NO_MODIFIERS;
    }

    public static boolean isModifierActive(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String modifierId)
    {
        AbilityModifiers modifiers = modifiers(access, ref);
        return modifiers != null && modifiers.isModifierActive(modifierId);
    }

    /** Stack count across every source; 0 when inactive, 1 for a binary talent. */
    public static int modifierStacks(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String modifierId)
    {
        AbilityModifiers modifiers = modifiers(access, ref);
        return modifiers != null ? modifiers.modifierStacks(modifierId) : 0;
    }

    /** The player's per-modifier switch; true when no ledger records it as off. */
    public static boolean isModifierEnabled(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String modifierId)
    {
        AbilityModifiers modifiers = modifiers(access, ref);
        return modifiers == null || modifiers.isModifierEnabled(modifierId);
    }

    /** Player-sourced grant. @return false if already active from ANY source. */
    public static boolean learnModifier(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref, String modifierId) {
        return ensureModifiers(commandBuffer, ref).learnModifier(modifierId);
    }

    /** Grant under a source key ("trait:Six_Eyes"). @return false if this source already granted it. */
    public static boolean learnModifier(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                                        String modifierId, String source)
    {
        return ensureModifiers(commandBuffer, ref).learnModifier(modifierId, source);
    }

    /** Removes EVERY grant of the modifier regardless of source. No ledger ⇒ nothing to remove. */
    public static boolean unlearnModifier(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref, String modifierId)
    {
        AbilityModifiers modifiers = modifiers(commandBuffer, ref);
        return modifiers != null && modifiers.unlearnModifier(modifierId);
    }

    /** Removes one source's grant; the modifier stays active while other sources remain. */
    public static boolean unlearnModifier(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                                          String modifierId, String source)
    {
        AbilityModifiers modifiers = modifiers(commandBuffer, ref);
        return modifiers != null && modifiers.unlearnModifier(modifierId, source);
    }

    /** Appends a stacking grant — does NOT de-duplicate, so each entry compounds. */
    public static void addModifierStack(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                                        String modifierId, String source)
    {
        ensureModifiers(commandBuffer, ref).addModifierStack(modifierId, source);
    }

    /** Removes one (id, source) stacking grant; remaining stacks survive. */
    public static boolean removeModifierStack(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                                              String modifierId, String source)
    {
        AbilityModifiers modifiers = modifiers(commandBuffer, ref);
        return modifiers != null && modifiers.removeModifierStack(modifierId, source);
    }

    /** Flips the per-modifier switch. @return false if already in that state. */
    public static boolean setModifierEnabled(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                                             String modifierId, boolean value)
    {
        // Switching something ON when nothing was ever off need not attach the ledger.
        if (value)
        {
            AbilityModifiers modifiers = modifiers(commandBuffer, ref);
            return modifiers != null && modifiers.setModifierEnabled(modifierId, true);
        }
        return ensureModifiers(commandBuffer, ref).setModifierEnabled(modifierId, false);
    }

    // ======================== cooldown inspection & manipulation ========================
    //
    // The readout and adjustment half: what a HUD draws, what a cooldown-reduction verb shifts.
    // Every read answers "nothing recovering" when the component is absent; every adjustment is a
    // no-op there, because an entity that has never spent a charge has no timer to move.

    /** Ticks until the ability's next charge (0 = one in hand). */
    public static long remaining(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                 String abilityId, long currentTick)
    {
        AbilityCooldowns cooldowns = cooldowns(access, ref);
        return cooldowns != null ? cooldowns.abilities().remaining(cooldowns.rowOf(abilityId), currentTick) : 0L;
    }

    /** Whether ANY move of the ability has a charge recovering — the move pools are separate from the ability's. */
    public static boolean anyMoveCooling(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                         String abilityId, long currentTick)
    {
        AbilityCooldowns cooldowns = cooldowns(access, ref);
        return cooldowns != null && cooldowns.anyMoveCooling(abilityId, currentTick);
    }

    /** Remaining ticks until the move's next charge (0 when one is in hand). */
    public static long moveCooldownRemaining(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                             String abilityId, int moveIndex, long currentTick)
    {
        AbilityCooldowns cooldowns = cooldowns(access, ref);
        return cooldowns != null ? cooldowns.moveCooldownRemaining(abilityId, moveIndex, currentTick) : 0L;
    }

    public static int chargesUsed(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId)
    {
        AbilityCooldowns cooldowns = cooldowns(access, ref);
        return cooldowns != null ? cooldowns.chargesUsed(abilityId) : 0;
    }

    public static long nextChargeTick(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId)
    {
        AbilityCooldowns cooldowns = cooldowns(access, ref);
        return cooldowns != null ? cooldowns.nextChargeTick(abilityId) : 0L;
    }

    public static long spendGateRemaining(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                          String abilityId, long currentTick)
    {
        AbilityCooldowns cooldowns = cooldowns(access, ref);
        return cooldowns != null ? cooldowns.spendGateRemaining(abilityId, currentTick) : 0L;
    }

    public static int moveChargesUsed(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                      String abilityId, int moveIndex)
    {
        AbilityCooldowns cooldowns = cooldowns(access, ref);
        return cooldowns != null ? cooldowns.moveChargesUsed(abilityId, moveIndex) : 0;
    }

    public static long moveNextChargeTick(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                          String abilityId, int moveIndex)
    {
        AbilityCooldowns cooldowns = cooldowns(access, ref);
        return cooldowns != null ? cooldowns.moveNextChargeTick(abilityId, moveIndex) : 0L;
    }

    public static long moveSpendGateRemaining(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                              String abilityId, int moveIndex, long currentTick)
    {
        AbilityCooldowns cooldowns = cooldowns(access, ref);
        return cooldowns != null ? cooldowns.moveSpendGateRemaining(abilityId, moveIndex, currentTick) : 0L;
    }

    /** Dynamically arms the ability's cooldown with a runtime period + charge cap (the TriggerCooldown verb). */
    public static void triggerCooldown(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                                       String abilityId, long currentTick, long cooldownTicks,
                                       int maxCharges, int tps, long betweenTicks)
    {
        ensureCooldowns(commandBuffer, ref).triggerCooldown(abilityId, currentTick, cooldownTicks, maxCharges, tps, betweenTicks);
    }

    /** The per-move counterpart of {@link #triggerCooldown}. */
    public static void triggerMoveCooldown(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                                           String abilityId, int moveIndex, int moveCount, long currentTick,
                                           long cooldownTicks, int maxCharges, long betweenTicks)
    {
        ensureCooldowns(commandBuffer, ref)
            .triggerMoveCooldown(abilityId, moveIndex, moveCount, currentTick, cooldownTicks, maxCharges, betweenTicks);
    }

    // The four adjustments below deliberately do NOT attach: shifting a timer that does not exist,
    // or refunding a charge that was never spent, is a no-op — attaching a component to record
    // "nothing happened" would put a cooldown table on every entity a cooldown-reduction aura sweeps.

    /** Shifts the ability's refill timer (negative = recovers sooner). No-op when nothing is recovering. */
    public static void adjustChargeTimer(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                         String abilityId, long deltaTicks, int tps)
    {
        AbilityCooldowns cooldowns = cooldowns(access, ref);
        if (cooldowns != null) cooldowns.adjustChargeTimer(abilityId, deltaTicks, tps);
    }

    /** The move-pool counterpart of {@link #adjustChargeTimer}. */
    public static void adjustMoveChargeTimers(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                              String abilityId, long deltaTicks)
    {
        AbilityCooldowns cooldowns = cooldowns(access, ref);
        if (cooldowns != null) cooldowns.adjustMoveChargeTimers(abilityId, deltaTicks);
    }

    /** Hands back up to {@code count} spent charges; returns how many landed. */
    public static int refundCharges(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                    String abilityId, int count)
    {
        AbilityCooldowns cooldowns = cooldowns(access, ref);
        return cooldowns != null ? cooldowns.refundCharges(abilityId, count) : 0;
    }

    /** Hands back spent charges on EVERY move of the ability; returns the total. */
    public static int refundMoveCharges(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                        String abilityId, int count)
    {
        AbilityCooldowns cooldowns = cooldowns(access, ref);
        return cooldowns != null ? cooldowns.refundMoveCharges(abilityId, count) : 0;
    }

    // ======================== trigger cadence & stat edges ========================
    //
    // Session-local pacing state for the OnTickInterval and OnStatThreshold doors. All of it reads
    // "never fired / nothing met" when absent, which is the correct cold start: a door with no
    // recorded next-tick fires on first sight and staggers itself from there.

    /** Next fire tick for an ability-level OnTickInterval door; 0 = fire ASAP (first sight). */
    public static long nextTriggerTick(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId)
    {
        AbilityCooldowns cooldowns = cooldowns(access, ref);
        return cooldowns != null ? cooldowns.nextTriggerTick(abilityId) : 0L;
    }

    public static void setNextTriggerTick(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                                          String abilityId, long tick)
    {
        ensureCooldowns(commandBuffer, ref).setNextTriggerTick(abilityId, tick);
    }

    /** Next fire tick for a MOVE-level OnTickInterval door; 0 = fire ASAP. */
    public static long moveNextTriggerTick(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                           String abilityId, int moveIndex)
    {
        AbilityCooldowns cooldowns = cooldowns(access, ref);
        return cooldowns != null ? cooldowns.moveNextTriggerTick(abilityId, moveIndex) : 0L;
    }

    public static void setMoveNextTriggerTick(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                                              String abilityId, int moveIndex, int moveCount, long tick)
    {
        ensureCooldowns(commandBuffer, ref).setMoveNextTriggerTick(abilityId, moveIndex, moveCount, tick);
    }

    /** Per-ability OnStatThreshold edge bitmask (bit i = site i met its threshold last poll). */
    public static int statEdgeMask(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId)
    {
        AbilityCooldowns cooldowns = cooldowns(access, ref);
        return cooldowns != null ? cooldowns.statEdgeMask(abilityId) : 0;
    }

    public static void setStatEdgeMask(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                                       String abilityId, int mask)
    {
        ensureCooldowns(commandBuffer, ref).setStatEdgeMask(abilityId, mask);
    }

    // ======================== learn / unlearn ========================

    /**
     * Learns the ability, seeding its starting level.
     *
     * <p>Only the components that actually gain data are attached: an ability learned at level 1
     * with no state and no toggle leaves the entity carrying nothing but its slot table.
     *
     * @return the new slot, or -1 when already known
     */
    public static int learn(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref, String abilityId, int level)
    {
        int slot = ensureSlots(commandBuffer, ref).learn(abilityId);
        if (slot < 0) return -1;
        if (level > AbilityExperience.DEFAULT_LEVEL) setLevel(commandBuffer, ref, abilityId, level);
        return slot;
    }

    /**
     * Forgets the ability everywhere. Each component drops its own record independently — no
     * ordering, and a component that never tracked the ability is simply untouched.
     *
     * <p>Takes an accessor rather than a buffer because forgetting can only ever REMOVE: a
     * component that is not attached has nothing recorded, so this never has to attach one. That
     * is what lets it run outside a tick, where only a {@code Store} is in hand.
     *
     * @return whether the ability was known
     */
    public static boolean unlearn(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId)
    {
        AbilitySlots slots = slots(access, ref);
        if (slots == null || slots.unlearn(abilityId) < 0) return false;

        AbilityExperience progress = experience(access, ref);
        if (progress != null) progress.forget(abilityId);
        AbilityStates states = states(access, ref);
        if (states != null) states.forget(abilityId);
        AbilityToggles toggles = toggles(access, ref);
        if (toggles != null) toggles.forget(abilityId);
        AbilityCooldowns cooldowns = cooldowns(access, ref);
        if (cooldowns != null) cooldowns.forget(abilityId);
        // Only the grants SCOPED to this ability go; a global talent that merely happens to target
        // it was earned independently and outlives the ability being forgotten.
        AbilityModifiers modifiers = modifiers(access, ref);
        if (modifiers != null) modifiers.forget(abilityId);
        return true;
    }

    // ======================== attach-on-write ========================
    //
    // These go through PendingComponents, NOT the engine's ensureAndGetComponent, and that is
    // load-bearing: a CommandBuffer's getComponent — and ensureAndGetComponent with it — reads only
    // the COMMITTED store, never the buffer's own pending queue. Two writers attaching the same book
    // component to one entity in one tick would both see null, both queue an add, and the second
    // flush would throw "Entity already contains component type" on the world thread.
    //
    // That is not hypothetical here: the book components have many writers per tick by design (a
    // learn from the unlock layer, an xp grant from a kill, a cooldown spend from the cast that
    // caused it), and dedup only works if EVERY writer shares the one map — so nothing in the
    // framework may attach one of these types any other way.

    public static AbilitySlots ensureSlots(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref) {
        return ensure(commandBuffer, ref, AbilitySlots.getComponentType());
    }

    public static AbilityExperience ensureExperience(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref) {
        return ensure(commandBuffer, ref, AbilityExperience.getComponentType());
    }

    public static AbilityStates ensureStates(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref) {
        return ensure(commandBuffer, ref, AbilityStates.getComponentType());
    }

    public static AbilityToggles ensureToggles(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref) {
        return ensure(commandBuffer, ref, AbilityToggles.getComponentType());
    }

    public static AbilityCooldowns ensureCooldowns(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref) {
        return ensure(commandBuffer, ref, AbilityCooldowns.getComponentType());
    }

    public static AbilityModifiers ensureModifiers(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref) {
        return ensure(commandBuffer, ref, AbilityModifiers.getComponentType());
    }

    public static AbilityLocks ensureLocks(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref) {
        return ensure(commandBuffer, ref, AbilityLocks.getComponentType());
    }

    private static <T extends Component<EntityStore>> T ensure(CommandBuffer<EntityStore> commandBuffer,
                                                               Ref<EntityStore> ref,
                                                               ComponentType<EntityStore, T> type)
    {
        return PendingComponents.ensure(commandBuffer.getStore(), commandBuffer, ref, type);
    }

    // ======================== attach-on-write, OUTSIDE a tick ========================
    //
    // The Store-taking twins, for the callers that genuinely have no CommandBuffer: a command, an
    // API entry point, anything driven from outside the ECS loop. Attaching through a Store is
    // legal there and ILLEGAL inside a system tick, which is exactly why these are separate
    // overloads rather than a widened ComponentAccessor parameter — a system holding only a Store
    // cannot reach them by accident, because inside a tick you are handed a CommandBuffer.
    //
    // If you are in a system, you want the CommandBuffer form above. No exceptions.

    public static AbilitySlots ensureSlots(Store<EntityStore> store, Ref<EntityStore> ref) {
        return store.ensureAndGetComponent(ref, AbilitySlots.getComponentType());
    }

    public static AbilityExperience ensureExperience(Store<EntityStore> store, Ref<EntityStore> ref) {
        return store.ensureAndGetComponent(ref, AbilityExperience.getComponentType());
    }

    public static AbilityStates ensureStates(Store<EntityStore> store, Ref<EntityStore> ref) {
        return store.ensureAndGetComponent(ref, AbilityStates.getComponentType());
    }

    public static AbilityToggles ensureToggles(Store<EntityStore> store, Ref<EntityStore> ref) {
        return store.ensureAndGetComponent(ref, AbilityToggles.getComponentType());
    }

    public static AbilityCooldowns ensureCooldowns(Store<EntityStore> store, Ref<EntityStore> ref) {
        return store.ensureAndGetComponent(ref, AbilityCooldowns.getComponentType());
    }

    public static AbilityModifiers ensureModifiers(Store<EntityStore> store, Ref<EntityStore> ref) {
        return store.ensureAndGetComponent(ref, AbilityModifiers.getComponentType());
    }

    public static AbilityLocks ensureLocks(Store<EntityStore> store, Ref<EntityStore> ref) {
        return store.ensureAndGetComponent(ref, AbilityLocks.getComponentType());
    }

    /** Flips the player's own switch from outside a tick (a command, a menu click). */
    public static void setEnabled(Store<EntityStore> store, Ref<EntityStore> ref, String abilityId, boolean value)
    {
        // Switching something ON when nothing was ever off need not attach the component.
        if (value)
        {
            AbilityToggles toggles = toggles(store, ref);
            if (toggles != null) toggles.setEnabled(abilityId, true);
            return;
        }
        ensureToggles(store, ref).setEnabled(abilityId, false);
    }

    /**
     * Sets an ability's level from outside a tick.
     *
     * @param commandBuffer the tick's buffer, or null when genuinely out of tick — then {@code store}
     *                      does the attaching
     */
    public static void setLevel(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                Ref<EntityStore> ref, String abilityId, int level)
    {
        AbilityExperience progress = commandBuffer != null
            ? ensureExperience(commandBuffer, ref) : ensureExperience(store, ref);
        progress.setLevel(abilityId, level);
    }

    /** The {@link #setLevel(Store, CommandBuffer, Ref, String, int)} sibling for banked xp. */
    public static void setExperience(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                     Ref<EntityStore> ref, String abilityId, int xp)
    {
        AbilityExperience progress = commandBuffer != null
            ? ensureExperience(commandBuffer, ref) : ensureExperience(store, ref);
        progress.setExperience(abilityId, xp);
    }

    /**
     * Sets an ability's state from outside a tick — what a radial slice does, since a wheel is
     * driven from a packet handler and holds no buffer.
     */
    public static void setState(Store<EntityStore> store, Ref<EntityStore> ref, String abilityId, String state) {
        ensureStates(store, ref).setState(abilityId, state);
    }
}
