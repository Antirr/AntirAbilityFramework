package me.antir.abilityframework.builtin.ability.api;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.components.AbilityLoadoutComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityUnlocksComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityModsComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityStorageComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityBlockingComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityDataComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityRecordsComponent;
import me.antir.abilityframework.builtin.ability.components.ValueOverridesComponent;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.keys.DataType;
import me.antir.abilityframework.builtin.ability.data.leveling.Leveling;
import me.antir.abilityframework.builtin.ability.data.registry.ModRegistry;
import me.antir.abilityframework.components.PendingAttach;
import me.antir.abilityframework.builtin.ability.data.leveling.Progression;
import me.antir.abilityframework.builtin.ability.data.unlock.UnlockGates;
import me.antir.abilityframework.builtin.ability.data.unlock.Unlocking;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityPrograms;
import me.antir.abilityframework.builtin.ability.data.mod.ModGrant;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.builtin.ability.data.loadout.EquipResult;
import me.antir.abilityframework.builtin.ability.data.loadout.LoadoutBar;
import me.antir.abilityframework.builtin.ability.data.LearnedAbility;
import me.antir.abilityframework.data.Names;

import javax.annotation.Nullable;

/**
 * Host-project entry point for ability operations.
 *
 * <ul>
 * <li>Components hold data and change only their own fields; nothing on a component fetches an entity.
 *     An operation that has to find the component first, or that spans several, lives here.</li>
 * <li>Reading one component is the engine's own {@code access.getComponent(ref, X.getComponentType())}.
 *     Players and NPCs carry storage, loadout, mods and data from spawn, players unlocks too ({@code CasterSetupSystem}), so
 *     those never need attaching; anything else is attached through {@code PendingAttach}.</li>
 * <li>Every method takes a {@link ComponentAccessor}: pass the command buffer inside a system tick and
 *     the store outside one.</li>
 * </ul>
 */
public final class AbilityApi
{
    private AbilityApi() {}

    // ======================== LIBRARY ========================
    /**
     * Learns the ability, attaching a library if needed. A null source is the owner's own claim.
     * Never lowers a level or duplicates a claim.
     *
     * <p>If the entity fails the ability's {@code Unlock} gate, the claim goes to
     * {@link AbilityUnlocksComponent} and the ability is invisible until the gate opens. Always learn
     * through here so the gate is checked; {@link Unlocking#isLocked} tells which happened.
     *
     * @return the row, wherever it landed
     */
    public static LearnedAbility learn(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick,
                                       AbilityKey ability, int level, @Nullable String source)
    {
        return Unlocking.claim(access, ref, tick, ability, level, source);
    }

    public static LearnedAbility learn(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick,
                                       String abilityId, int level, @Nullable String source)
    {
        return learn(access, ref, tick, AbilityKey.of(abilityId), level, source);
    }

    /**
     * Learns the ability with its {@code Unlock} gate waived and every gated move open (NPC role kits,
     * operator commands). Fires no {@link me.antir.abilityframework.builtin.ability.api.events.AbilityUnlocked}.
     */
    public static LearnedAbility grant(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick,
                                       AbilityKey ability, int level, @Nullable String source)
    {
        return Unlocking.grant(access, ref, tick, ability, level, source);
    }

    public static LearnedAbility grant(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick,
                                       String abilityId, int level, @Nullable String source)
    {
        return grant(access, ref, tick, AbilityKey.of(abilityId), level, source);
    }

    /**
     * Sets an ability's level, firing {@link me.antir.abilityframework.builtin.ability.api.events.AbilityLevelUp}
     * and the authored {@code OnLevelUp} blocks ({@code row.setLevel} does neither).
     *
     * <p>A claim still waiting on its unlock gate is raised silently. Never demotes; use {@link #lowerLevel}.
     *
     * @return the row, or null when the ability is neither known nor claimed
     */
    @Nullable
    public static LearnedAbility setLevel(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick,
                                          int tps, @Nullable AbilityKey ability, int level)
    {
        if (ref == null || !ref.isValid()) return null;
        AbilityStorageComponent storage = access.getComponent(ref, AbilityStorageComponent.getComponentType());
        LearnedAbility row = storage != null ? storage.getRow(ability) : null;
        if (row != null)
        {
            Progression.setLevel(access, ref, tick, tps, row.key(), level);
            return row;
        }

        AbilityUnlocksComponent unlocks = access.getComponent(ref, AbilityUnlocksComponent.getComponentType());
        LearnedAbility claim = unlocks != null ? unlocks.row(ability) : null;
        if (claim == null) return null;

        if (claim.level() < level)
        {
            claim.setLevel(level);
            Unlocking.raiseAbility(access, ref, tick, claim.key());
        }
        return claim;
    }

    @Nullable
    public static LearnedAbility setLevel(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick,
                                          int tps, @Nullable String abilityId, int level)
    {
        return setLevel(access, ref, tick, tps, AbilityKey.find(abilityId), level);
    }

    /**
     * Opens one gated move of a known ability outright (a role's extra move, a reward, a command).
     * {@link #grant} opens every gated move instead.
     *
     * @return whether anything opened; false for an ability the entity has not learned, one nothing
     *         compiled, and a move name it does not declare
     */
    public static boolean unlockMove(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                     @Nullable AbilityKey ability, @Nullable String moveName)
    {
        if (ref == null || !ref.isValid() || moveName == null || moveName.isEmpty()) return false;

        AbilityStorageComponent storage = access.getComponent(ref, AbilityStorageComponent.getComponentType());
        LearnedAbility row = storage != null ? storage.getRow(ability) : null;
        if (row == null) return false;

        // The file's program, not the caster's: only files may gate moves, and mod moves append after.
        ProgramRegistry.Compiled compiled = ProgramRegistry.of(ability);
        int move = compiled != null ? compiled.indexOf(moveName) : -1;
        if (move < 0 || move >= UnlockGates.MAX_MOVES) return false;

        long bit = 1L << move;
        if ((row.unlockedMoves() & bit) != 0L) return false;

        row.setUnlockedMoves(row.unlockedMoves() | bit);
        return true;
    }

    public static boolean unlockMove(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                     @Nullable String abilityId, @Nullable String moveName)
    {
        return unlockMove(access, ref, AbilityKey.find(abilityId), moveName);
    }

    // ======================== MODS ========================
    /**
     * Grants a structural mod on one entity: the ability recompiles with the mod's document merged
     * over it. The compile is cached per distinct mod combination, so a modded cast costs the same.
     *
     * <ul>
     * <li>The source is the key: granting again replaces what that source held.</li>
     * <li>Indefinite grants ({@code seconds} 0) are not saved and must be regranted; timed ones are
     *     (see {@code ModGrant}).</li>
     * </ul>
     *
     * @param source  who is holding it; the key {@code ModGrant.revoke} lifts by
     * @param modId   the mod asset's id; an unloaded one is held and applies once it loads
     * @param seconds how long, or 0 to hold it until revoked
     * @return whether it was placed
     */
    public static boolean grantMod(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                   long tick, int tps, String source, String modId, float seconds)
    {
        return ModGrant.of(source, modId).seconds(seconds).grant(access, ref, tick, tps);
    }

    /**
     * As above with a stack count. Effective stacks are summed across sources and capped by the mod's
     * {@code Stacking.Max}; a non-stacking mod clamps to one.
     *
     * @param stacks how many; anything below one is one
     */
    public static boolean grantMod(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                   long tick, int tps, String source, String modId, int stacks, float seconds)
    {
        return ModGrant.of(source, modId).stacks(stacks).seconds(seconds).grant(access, ref, tick, tps);
    }

    /** Effective stacks of a mod: summed across sources and capped by the mod's ceiling. */
    public static int modStacks(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                @Nullable String modId, long tick, int tps)
    {
        if (ref == null || !ref.isValid()) return 0;
        AbilityModsComponent held = access.getComponent(ref, AbilityModsComponent.getComponentType());
        return held != null ? held.stacksOf(modId, tick, tps) : 0;
    }

    /** Lifts whatever {@code source} granted; a no-op when it granted nothing. */
    public static boolean revokeMods(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, String source)
    {
        if (ref == null || !ref.isValid()) return false;
        AbilityModsComponent mods = access.getComponent(ref, AbilityModsComponent.getComponentType());
        return mods != null && mods.clear(source);
    }

    // ======================== VALUE OVERRIDES ========================
    /** Lifts whatever {@code source} placed; a no-op when it placed nothing. */
    public static boolean revokeOverrides(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, String source)
    {
        if (ref == null || !ref.isValid()) return false;
        ValueOverridesComponent overrides = access.getComponent(ref, ValueOverridesComponent.getComponentType());
        return overrides != null && overrides.clear(source);
    }

    // ======================== BLOCKING ========================
    /**
     * Places or refreshes a block. Keyed by {@code source}: re-applying replaces rather than stacks.
     *
     * @param filter  canonical spelling of tags and/or ability ids, see {@link AbilityBlockingComponent#filter}
     * @param seconds 0 holds it until lifted
     * @param only    treat {@code filter} as a permit list
     */
    public static void block(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                             long tick, int tps, String source, String filter, float seconds, boolean only)
    {
        if (ref == null || !ref.isValid() || source == null || source.isEmpty()) return;

        AbilityBlockingComponent blocks = PendingAttach.attach(access, ref, AbilityBlockingComponent.getComponentType(),
            AbilityBlockingComponent::new, tick);
        blocks.set(source, filter, seconds, only, tick, tps);
    }

    /** Lifts whatever {@code source} placed; a no-op when it placed nothing. */
    public static boolean unblock(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, String source)
    {
        if (ref == null || !ref.isValid()) return false;
        AbilityBlockingComponent blocks = access.getComponent(ref, AbilityBlockingComponent.getComponentType());
        return blocks != null && blocks.clear(source);
    }

    // ======================== DATA ========================
    /** One key's value on any entity; an entity holding no data answers the key's identity. */
    public static float dataValue(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, DataKey key)
    {
        if (ref == null || !ref.isValid()) return key.identity();
        AbilityDataComponent data = access.getComponent(ref, AbilityDataComponent.getComponentType());
        return data != null ? data.get(key) : key.identity();
    }

    /** One single-valued record on any entity, absence-tolerant. */
    @Nullable
    public static <T> T record(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, DataType<T> type)
    {
        if (ref == null || !ref.isValid()) return null;
        AbilityRecordsComponent records = access.getComponent(ref, AbilityRecordsComponent.getComponentType());
        return records != null ? records.get(type) : null;
    }

    /** One row of a keyed record type on any entity, absence-tolerant. */
    @Nullable
    public static <T> T recordRow(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                  DataType<T> type, @Nullable String key)
    {
        if (ref == null || !ref.isValid()) return null;
        AbilityRecordsComponent records = access.getComponent(ref, AbilityRecordsComponent.getComponentType());
        return records != null ? records.row(type, key) : null;
    }

    // ======================== PROGRESSION ========================
    /**
     * The ability's leveling as this entity's mods leave it. Anything holding the owner must use this
     * rather than the storage's own answer, or a mod retuning {@code XpToNext} or adding
     * {@code OnLevelUp} is never felt.
     */
    public static Leveling leveling(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, @Nullable AbilityKey ability)
    {
        if (!ModRegistry.isEmpty())
        {
            ProgramRegistry.Compiled compiled = AbilityPrograms.of(access, ref, ability);
            if (compiled != null) return compiled.leveling();
        }

        AbilityStorageComponent storage = ref != null && ref.isValid()
            ? access.getComponent(ref, AbilityStorageComponent.getComponentType()) : null;
        if (storage != null) return storage.getLevelingForAbility(ability);

        ProgramRegistry.Compiled compiled = ProgramRegistry.of(ability);
        return compiled != null ? compiled.leveling() : Leveling.NONE;
    }

    /**
     * Banks experience on an ability, levelling it if the curve allows. No-op for an unlearned
     * ability or one with no curve. Play-driven earning belongs in a {@code Leveling.Experience} tap.
     *
     * @return levels gained; 0 for a grant that banked without levelling, or was refused
     */
    public static int grantExperience(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick,
                                      int tps, @Nullable AbilityKey ability, float amount)
    {
        return Progression.grant(access, ref, tick, tps, ability, amount, Names.UNKNOWN);
    }

    public static int grantExperience(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick,
                                      int tps, @Nullable String abilityId, float amount)
    {
        return grantExperience(access, ref, tick, tps, AbilityKey.find(abilityId), amount);
    }

    /**
     * Grants levels outright, bypassing the curve. Fires level-up but no experience event.
     *
     * @return levels actually gained, after clamping to the ability's cap
     */
    public static int grantLevels(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick,
                                  int tps, @Nullable AbilityKey ability, int levels)
    {
        return Progression.grantLevels(access, ref, tick, tps, ability, levels);
    }

    public static int grantLevels(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick,
                                  int tps, @Nullable String abilityId, int levels)
    {
        return grantLevels(access, ref, tick, tps, AbilityKey.find(abilityId), levels);
    }

    /**
     * Takes experience back through the same curve, demoting as needed (landing at the top of the
     * level below). Gated moves that no longer qualify close and {@code OnLevelDown} blocks run.
     *
     * @param amount how much to take, as a positive magnitude
     * @return levels lost; 0 for a drain that only emptied the bar, or was refused
     */
    public static int drainExperience(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick,
                                      int tps, @Nullable AbilityKey ability, float amount)
    {
        return Progression.drain(access, ref, tick, tps, ability, amount);
    }

    public static int drainExperience(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick,
                                      int tps, @Nullable String abilityId, float amount)
    {
        return drainExperience(access, ref, tick, tps, AbilityKey.find(abilityId), amount);
    }

    /**
     * Lowers an ability to a level ({@link #setLevel} never demotes). Banked experience is clamped to
     * the new bar; fires {@code AbilityLevelDown} and {@code OnLevelDown} per level lost.
     *
     * @param level the level to end at; clamped to at least one
     * @return levels lost; 0 for no move, or an ability the entity does not know
     */
    public static int lowerLevel(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick,
                                 int tps, @Nullable AbilityKey ability, int level)
    {
        return Progression.lowerLevel(access, ref, tick, tps, ability, level);
    }

    public static int lowerLevel(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick,
                                 int tps, @Nullable String abilityId, int level)
    {
        return lowerLevel(access, ref, tick, tps, AbilityKey.find(abilityId), level);
    }

    /**
     * Forgets the ability whatever claims it, including a claim waiting on its gate. Attaches nothing.
     * Runs {@code OnRevoked} after the row is gone.
     *
     * @return whether it was known or claimed
     */
    public static boolean unlearn(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, @Nullable AbilityKey ability)
    {
        if (ref == null || !ref.isValid()) return false;

        LearnedAbility[] revocable = Progression.revocable(access, ref);

        AbilityStorageComponent storage = access.getComponent(ref, AbilityStorageComponent.getComponentType());
        boolean removed = storage != null && storage.unlearn(ability);

        AbilityUnlocksComponent unlocks = access.getComponent(ref, AbilityUnlocksComponent.getComponentType());
        if (unlocks != null && unlocks.drop(ability)) removed = true;

        Progression.revokedSince(access, ref, tickOf(access), revocable);
        return removed;
    }

    public static boolean unlearn(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, @Nullable String abilityId) {
        return unlearn(access, ref, AbilityKey.find(abilityId));
    }

    /** Drops one source's claim from both library and pending unlocks; the row goes only if unclaimed. */
    public static boolean revoke(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                 @Nullable AbilityKey ability, @Nullable String source)
    {
        if (ref == null || !ref.isValid()) return false;

        LearnedAbility[] revocable = Progression.revocable(access, ref);

        AbilityStorageComponent storage = access.getComponent(ref, AbilityStorageComponent.getComponentType());
        boolean dropped = storage != null && storage.revoke(ability, source);

        AbilityUnlocksComponent unlocks = access.getComponent(ref, AbilityUnlocksComponent.getComponentType());
        if (unlocks != null && unlocks.revoke(ability, source)) dropped = true;

        // Fires OnRevoked only for rows that went entirely (checked against the library, not `dropped`).
        Progression.revokedSince(access, ref, tickOf(access), revocable);
        return dropped;
    }

    public static boolean revoke(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                 @Nullable String abilityId, @Nullable String source)
    {
        return revoke(access, ref, AbilityKey.find(abilityId), source);
    }

    /** Drops a source's claim on every ability it granted or promised; how many rows went entirely. */
    public static int revokeAll(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, @Nullable String source)
    {
        if (ref == null || !ref.isValid()) return 0;

        LearnedAbility[] revocable = Progression.revocable(access, ref);

        AbilityStorageComponent storage = access.getComponent(ref, AbilityStorageComponent.getComponentType());
        int dropped = storage != null ? storage.revokeAll(source) : 0;

        AbilityUnlocksComponent unlocks = access.getComponent(ref, AbilityUnlocksComponent.getComponentType());
        int total = unlocks != null ? dropped + unlocks.revokeAll(source) : dropped;

        Progression.revokedSince(access, ref, tickOf(access), revocable);
        return total;
    }

    private static long tickOf(ComponentAccessor<EntityStore> access) {
        return access.getExternalData().getWorld().getTick();
    }

    // ======================== UNLOCKS ========================
    /**
     * Re-tests everything one entity is waiting on, ignoring signals. The framework calls it on join
     * and after reload; hosts call it after changes no signal reports.
     */
    public static boolean settleUnlocks(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, long tick)
    {
        return Unlocking.settle(access, ref, tick);
    }

    // ======================== INPUT ========================
    /**
     * The ability an input slot press addresses, or {@link AbilityKey#NONE}.
     *
     * @param barName a bar to read regardless of focus, or null for the focused one
     */
    public static AbilityKey resolveInputKey(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                             @Nullable String barName, int inputSlot)
    {
        if (ref == null || !ref.isValid()) return AbilityKey.NONE;
        AbilityLoadoutComponent loadout = access.getComponent(ref, AbilityLoadoutComponent.getComponentType());
        if (loadout == null) return AbilityKey.NONE;

        return barName == null || barName.isEmpty()
            ? loadout.keyAt(inputSlot) : loadout.keyAt(barName, inputSlot);
    }

    /** {@link #resolveInputKey} by name, or null. */
    @Nullable
    public static String resolveInput(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                      @Nullable String barName, int inputSlot)
    {
        AbilityKey key = resolveInputKey(access, ref, barName, inputSlot);
        return key.isNone() ? null : key.name();
    }

    // ======================== LOADOUT ========================
    /**
     * Equips a learned ability into a bar slot.
     *
     * @param slotIndex the slot, or -1 for the bar's first empty one
     */
    public static EquipResult equip(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick,
                                    @Nullable String barName, int slotIndex, AbilityKey ability)
    {
        if (ref == null || !ref.isValid()) return EquipResult.NO_BAR;
        AbilityLoadoutComponent loadout = access.getComponent(ref, AbilityLoadoutComponent.getComponentType());
        if (loadout == null) return EquipResult.NO_BAR;
        LoadoutBar bar = barName == null || barName.isEmpty() ? loadout.activeBar() : loadout.bar(barName);
        if (bar == null) return EquipResult.NO_BAR;

        AbilityStorageComponent storage = access.getComponent(ref, AbilityStorageComponent.getComponentType());
        if (storage == null || !storage.knows(ability)) return EquipResult.NOT_LEARNED;

        // The caster's tags, since a mod may retag. No program reads as untagged (open bars only).
        ProgramRegistry.Compiled compiled = AbilityPrograms.of(access, ref, ability);
        if (!bar.canAccept(compiled != null ? compiled.tags() : null)) return EquipResult.NOT_ACCEPTED;

        int slot = slotIndex >= 0 ? slotIndex : bar.firstEmptySlot();
        if (slot < 0 || slot >= bar.capacity()) return EquipResult.BAD_SLOT;

        // Putting something back in the slot it already occupies is not a duplicate.
        int held = bar.indexOf(ability);
        if (!bar.allowsDuplicates() && held >= 0 && held != slot) return EquipResult.DUPLICATE;

        bar.setSlot(slot, ability);
        loadout.markEquippedStale();
        return EquipResult.OK;
    }

    public static EquipResult equip(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick,
                                    @Nullable String barName, int slotIndex, String abilityId)
    {
        AbilityKey key = AbilityKey.find(abilityId);
        return key != null ? equip(access, ref, tick, barName, slotIndex, key) : EquipResult.NOT_LEARNED;
    }

    // ======================== FOCUS AND SELECTION ========================
    /**
     * The bar's selected slot (what a slotless button presses), or -1 for none or no loadout.
     *
     * @param barName a bar to read regardless of focus, or null for the focused one
     */
    public static int selectedSlot(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                   @Nullable String barName)
    {
        if (ref == null || !ref.isValid()) return -1;
        AbilityLoadoutComponent loadout = access.getComponent(ref, AbilityLoadoutComponent.getComponentType());
        return loadout != null ? loadout.selectedSlot(barName) : -1;
    }

    /**
     * Moves a bar's selection to a slot.
     *
     * @param barName a bar to select in regardless of focus, or null for the focused one
     * @return whether the selection moved
     */
    public static boolean select(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                 @Nullable String barName, int slot)
    {
        if (ref == null || !ref.isValid()) return false;
        AbilityLoadoutComponent loadout = access.getComponent(ref, AbilityLoadoutComponent.getComponentType());
        return loadout != null && loadout.select(barName, slot);
    }

    /**
     * Clears a bar's selection back to its default position.
     *
     * @param barName a bar to clear regardless of focus, or null for the focused one
     * @return whether the cursor moved
     */
    public static boolean deselect(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                   @Nullable String barName)
    {
        if (ref == null || !ref.isValid()) return false;
        AbilityLoadoutComponent loadout = access.getComponent(ref, AbilityLoadoutComponent.getComponentType());
        return loadout != null && loadout.deselect(barName);
    }

    /** The focused bar's name, or {@code ""} for an entity with no loadout and none focused. */
    public static String activeBar(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref)
    {
        if (ref == null || !ref.isValid()) return "";
        AbilityLoadoutComponent loadout = access.getComponent(ref, AbilityLoadoutComponent.getComponentType());
        return loadout != null ? loadout.activeBarName() : "";
    }

    /**
     * Focuses a bar by name. Unqualified presses address it from here on.
     *
     * @return whether focus moved; false for an entity with no loadout and for a name it does not have
     */
    public static boolean focusBar(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                   @Nullable String barName)
    {
        if (ref == null || !ref.isValid()) return false;
        AbilityLoadoutComponent loadout = access.getComponent(ref, AbilityLoadoutComponent.getComponentType());
        if (loadout == null || loadout.bar(barName) == null) return false;
        return loadout.setActiveBar(barName);
    }

    /**
     * Focuses whichever of {@code candidates} was focused most recently, else {@code fallback}. Used on
     * item swap-in so a cycling item resumes where the player left it.
     *
     * @return the bar now focused, or null when nothing was
     */
    @Nullable
    public static String restoreBar(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                    @Nullable String[] candidates, @Nullable String fallback)
    {
        if (ref == null || !ref.isValid()) return null;
        AbilityLoadoutComponent loadout = access.getComponent(ref, AbilityLoadoutComponent.getComponentType());
        if (loadout == null) return null;

        LoadoutBar bar = loadout.restoreFocus(candidates, fallback);
        return bar != null ? bar.name() : null;
    }

    /**
     * {@link #restoreBar}'s answer without moving focus, for keys that address a set of bars while
     * focus may sit elsewhere (e.g. on a held layer's bar).
     *
     * @return the bar's name, or null when neither the history nor the fallback named an installed one
     */
    @Nullable
    public static String recentBar(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                   @Nullable String[] candidates, @Nullable String fallback)
    {
        if (ref == null || !ref.isValid()) return null;
        AbilityLoadoutComponent loadout = access.getComponent(ref, AbilityLoadoutComponent.getComponentType());
        if (loadout == null) return null;

        LoadoutBar bar = loadout.recentBarOf(candidates, fallback);
        return bar != null ? bar.name() : null;
    }

    /**
     * Steps focus to another bar.
     *
     * @param names an explicit cycle order, or null/empty for every cyclable bar in layout order
     * @return the newly focused bar's name, or null when nothing else was reachable
     */
    @Nullable
    public static String cycleBar(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                  @Nullable String[] names, int direction)
    {
        if (ref == null || !ref.isValid()) return null;
        AbilityLoadoutComponent loadout = access.getComponent(ref, AbilityLoadoutComponent.getComponentType());
        if (loadout == null) return null;

        LoadoutBar bar = names == null || names.length == 0
            ? loadout.cycleBar(direction) : loadout.cycleBarWithin(names, direction);
        return bar != null ? bar.name() : null;
    }
}
