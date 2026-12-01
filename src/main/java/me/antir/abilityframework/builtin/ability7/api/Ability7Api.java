package me.antir.abilityframework.builtin.ability7.api;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.asset.A7AbilityAsset;
import me.antir.abilityframework.builtin.ability7.asset.A7ModifierAsset;
import me.antir.abilityframework.builtin.ability7.compile.CompiledModifier;
import me.antir.abilityframework.builtin.ability7.compile.CompiledMove;
import me.antir.abilityframework.builtin.ability7.compile.Tokens;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.component.CastState;
import me.antir.abilityframework.builtin.ability7.core.progression.Progression;
import me.antir.abilityframework.builtin.ability7.runtime.Bake;
import me.antir.abilityframework.builtin.ability7.runtime.Casts;
import me.antir.abilityframework.builtin.ability7.runtime.Decks;
import me.antir.abilityframework.builtin.ability7.runtime.EndReason;

import javax.annotation.Nullable;
import java.util.Map;

/**
 * The door a host mod, a command or NPC code uses. Takes the store: callers are commands, join hooks
 * and world tasks, all on the world thread outside a system tick.
 */
public final class Ability7Api
{
    private Ability7Api() {}

    /** The caster's set, attaching it (and the always-present cast state) when missing. */
    public static AbilitySet ensure(Store<EntityStore> store, Ref<EntityStore> ref)
    {
        AbilitySet set = store.getComponent(ref, Ability7.abilitySetType());
        if (set == null)
        {
            set = new AbilitySet();
            store.addComponent(ref, Ability7.abilitySetType(), set);
        }
        if (store.getComponent(ref, Ability7.castStateType()) == null) store.addComponent(ref, Ability7.castStateType(), new CastState());
        return set;
    }

    /**
     * Learns an ability without equipping it, bypassing its {@code Unlock}. A first learn runs its
     * {@code OnLearned} and the learn notices. @return false when no such ability asset exists
     */
    public static boolean learn(Store<EntityStore> store, Ref<EntityStore> ref, String abilityId, int level)
    {
        ensure(store, ref);
        return Progression.learn(store, store, ref, abilityId, level, false, null) >= 0;
    }

    /**
     * Learns an ability and equips it into the first free loadout slot.
     *
     * @return the loadout slot, -1 when learned but the loadout is full, -2 when no such ability exists
     */
    public static int grant(Store<EntityStore> store, Ref<EntityStore> ref, String abilityId, int level)
    {
        if (!learn(store, ref, abilityId, level)) return -2;
        return equip(store, ref, abilityId, -1);
    }

    /**
     * Equips a learned ability ({@code slot < 0}: the first free slot), replacing whatever held that slot.
     *
     * @return the loadout slot, or -1 when it is not learned, the slot is out of range or the loadout is full
     */
    public static int equip(Store<EntityStore> store, Ref<EntityStore> ref, String abilityId, int slot) {
        return equip(store, store, ref, abilityId, slot);
    }

    /** As above, writing through {@code access} (a command buffer when called inside a tick). */
    public static int equip(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId, int slot)
    {
        AbilitySet set = Progression.currentSet(store, access, ref);
        if (set == null) return -1;
        int size = Ability7.config().loadoutTotal();
        String[] loadout = set.loadout(size);
        if (slot >= 0 && slot < loadout.length && !loadout[slot].isEmpty() && !loadout[slot].equals(abilityId)) unequip(store, access, ref, loadout[slot]);
        return set.equip(abilityId, slot, size);
    }

    /**
     * Makes a loadout bar the active one (wrapped into range): the slot keys press its slots and only its abilities bind
     * keys. @return the bar now active, or -1 when the entity has no ability set
     */
    public static int setBar(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, int bar)
    {
        AbilitySet set = access.getComponent(ref, Ability7.abilitySetType());
        if (set == null) return -1;
        set.setBar(bar);
        return set.bar();
    }

    /** Steps the active bar by {@code delta} (1 next, -1 previous). @return the bar now active, or -1 */
    public static int cycleBar(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, int delta)
    {
        AbilitySet set = access.getComponent(ref, Ability7.abilitySetType());
        if (set == null) return -1;
        set.setBar(set.bar() + delta);
        return set.bar();
    }

    /** Takes an ability out of the loadout (still learned); its running casts end with Swapped. */
    public static boolean unequip(Store<EntityStore> store, Ref<EntityStore> ref, String abilityId) {
        return unequip(store, store, ref, abilityId);
    }

    public static boolean unequip(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId)
    {
        AbilitySet set = access.getComponent(ref, Ability7.abilitySetType());
        if (set == null) return false;
        int slot = set.slotOf(abilityId);
        if (slot >= 0) Casts.endAbility(store, access, ref, slot, EndReason.Swapped);
        return set.unequip(abilityId);
    }

    // ======================== DECKS ========================
    /**
     * Puts a card in one slot of a learned ability's deck ({@code cardId} "" empties it). The card must be a
     * learned ability (owning it is what lets it be played) whose card move is one instant move. The key is
     * rebound, so the client's string changes with it.
     *
     * @param mode the mode whose decks to edit ({@code DecksPerMode}); null = the chosen one
     * @param slot from 0
     * @return null when done, else why not
     */
    @Nullable
    public static String setDeckCard(Store<EntityStore> store, Ref<EntityStore> ref, String abilityId, @Nullable String mode,
                                     String deck, int slot, String cardId)
    {
        AbilitySet set = store.getComponent(ref, Ability7.abilitySetType());
        AbilitySet.Instance owner = owner(set, abilityId);
        if (owner == null) return abilityId + " is not learned.";
        String why = checkMode(owner, mode);
        if (why != null) return why;
        Map<String, CompiledMove.Chain> decks = Decks.declared(owner.resolved);
        CompiledMove.Chain chain = decks.get(deck);
        if (chain == null) return abilityId + " has no deck '" + deck + "' (decks: " + String.join(", ", decks.keySet()) + ").";
        if (slot < 0 || slot >= chain.size()) return "Deck " + deck + " has slots 1 to " + chain.size() + ".";
        why = checkCard(set, cardId, chain.cardMove());
        if (why != null) return why;
        String m = modeOf(owner, mode);
        String[] cards = Decks.ids(owner, m, chain);
        cards[slot] = cardId;
        owner.decks.put(Decks.key(m, deck), cards);
        set.markDirty(AbilitySet.DIRTY_BIND);
        return null;
    }

    /**
     * Sets one press-pattern slot (the ability's {@code Specials}) in {@code mode}: its keys ({@code null} keeps
     * them; an empty array clears them) and its card ({@code null} keeps it; "" clears it). A page edits the two
     * apart; only a slot with legal keys and a card plays. Rebinds.
     *
     * @param slot from 0
     * @return null when done, else why not
     */
    @Nullable
    public static String setSpecial(Store<EntityStore> store, Ref<EntityStore> ref, String abilityId, @Nullable String mode,
                                    int slot, @Nullable byte[] keys, @Nullable String cardId)
    {
        AbilitySet set = store.getComponent(ref, Ability7.abilitySetType());
        AbilitySet.Instance owner = owner(set, abilityId);
        if (owner == null) return abilityId + " is not learned.";
        String why = checkMode(owner, mode);
        if (why != null) return why;
        CompiledMove.Specials specials = owner.resolved.specials;
        if (specials == null) return abilityId + " has no press patterns.";
        if (slot < 0 || slot >= specials.size()) return "Pattern slots are 1 to " + specials.size() + ".";
        if (keys != null && keys.length > Tokens.MAX_KEYS) return "A pattern is at most " + Tokens.MAX_KEYS + " keys.";
        if (cardId != null)
        {
            why = checkCard(set, cardId, specials.cardMove());
            if (why != null) return why;
        }
        String m = modeOf(owner, mode);
        CompiledMove.Special[] slots = Decks.slots(owner, m, specials);
        CompiledMove.Special was = slots[slot];
        byte[] k = keys != null ? keys : was != null ? was.keys() : new byte[0];
        String c = cardId != null ? cardId : was != null ? was.card() : "";
        CompiledMove.Special next = new CompiledMove.Special(k, c);
        slots[slot] = next.isEmpty() ? null : next;
        Decks.saveSlots(owner, m, slots);
        set.markDirty(AbilitySet.DIRTY_BIND);
        return null;
    }

    /**
     * Sets a var of a learned ability (clamped to its Min..Max), as the {@code SetVar} op does: a host's way to
     * feed what the ability reads (a deck's {@code Open} slot count from a mastery level). Rebinds.
     *
     * @return false when the ability is not learned or has no such var
     */
    public static boolean setVar(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId, String var, float value)
    {
        AbilitySet set = access.getComponent(ref, Ability7.abilitySetType());
        AbilitySet.Instance owner = owner(set, abilityId);
        if (owner == null) return false;
        int slot = owner.resolved.varSlots.getInt(var);
        if (slot < 0 || slot >= owner.vars.length) return false;
        owner.vars[slot] = owner.resolved.vars.clamp(slot, value);
        if (slot < owner.varTouched.length) owner.varTouched[slot] = 0L;
        set.markDirty(AbilitySet.DIRTY_BIND);
        return true;
    }

    /** A var of a learned ability, or {@code fallback}. */
    public static float var(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId, String var, float fallback)
    {
        AbilitySet.Instance owner = owner(access.getComponent(ref, Ability7.abilitySetType()), abilityId);
        if (owner == null) return fallback;
        int slot = owner.resolved.varSlots.getInt(var);
        return slot >= 0 && slot < owner.vars.length ? owner.vars[slot] : fallback;
    }

    /**
     * Asks the binder to rebuild this entity's keys: a host calls it whenever a synced term it registered
     * ({@code AbilityExtensions.term(..., synced)}) may have changed, a mode toggled or an item swapped.
     */
    public static void rebind(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref)
    {
        AbilitySet set = access.getComponent(ref, Ability7.abilitySetType());
        if (set != null) set.markDirty(AbilitySet.DIRTY_BIND);
    }

    /** A learned, baked ability's instance, or null. */
    @Nullable
    public static AbilitySet.Instance owner(@Nullable AbilitySet set, String abilityId)
    {
        if (set == null) return null;
        Bake.bake(set);
        int s = set.slotOf(abilityId);
        return s >= 0 && set.get(s).resolved != null ? set.get(s) : null;
    }

    /** The mode to edit: the one given (DecksPerMode), else the chosen one. */
    @Nullable
    private static String modeOf(AbilitySet.Instance owner, @Nullable String mode) {
        return mode != null && owner.resolved.decksPerMode ? mode : Decks.playedMode(owner);
    }

    @Nullable
    private static String checkMode(AbilitySet.Instance owner, @Nullable String mode)
    {
        if (mode == null || !owner.resolved.decksPerMode) return null;
        return owner.resolved.modes.modeIndex(mode) >= 0 ? null : owner.id + " has no mode '" + mode + "'.";
    }

    @Nullable
    private static String checkCard(AbilitySet set, String cardId, String cardMove)
    {
        if (cardId.isEmpty()) return null;
        int c = set.slotOf(cardId);
        if (c < 0 || set.get(c).resolved == null) return cardId + " is not a learned card.";
        return Decks.playMove(set.get(c).resolved, cardMove) == null ? cardId + " is not a card (it needs one instant move)." : null;
    }

    /** Forgets an ability entirely. */
    /**
     * Learns an ability on behalf of {@code source} (an archetype, a skill node), bypassing its Unlock; learning
     * is idempotent (never lowers a level) and the source is remembered, so {@link #revokeAll} takes back only
     * what that source gave. Safe inside a tick: pass the command buffer as {@code access}.
     *
     * @return false when no such ability asset exists
     */
    public static boolean learn(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId, int level,
                                String source)
    {
        if (Progression.learn(store, access, ref, abilityId, level, false, null) < 0) return false;
        // The set a learn inside a tick just made is still pending, not on the entity yet.
        AbilitySet set = Progression.currentSet(store, access, ref);
        AbilitySet.Instance inst = set != null && set.slotOf(abilityId) >= 0 ? set.get(set.slotOf(abilityId)) : null;
        if (inst == null) return true;
        for (String c : inst.claims)
        {
            if (c.equals(source)) return true;
        }
        String[] next = java.util.Arrays.copyOf(inst.claims, inst.claims.length + 1);
        next[inst.claims.length] = source;
        inst.claims = next;
        return true;
    }

    /**
     * Drops {@code source}'s claim on one ability, forgetting it when that was its last claim (a skill node refunded).
     * @return whether it was forgotten
     */
    public static boolean unclaim(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId, String source)
    {
        AbilitySet set = Progression.currentSet(store, access, ref);
        int slot = set != null ? set.slotOf(abilityId) : -1;
        if (slot < 0) return false;
        AbilitySet.Instance inst = set.get(slot);
        java.util.List<String> claims = new java.util.ArrayList<>(java.util.Arrays.asList(inst.claims));
        if (!claims.remove(source)) return false;
        inst.claims = claims.toArray(String[]::new);
        if (!claims.isEmpty()) return false;
        Casts.endAbility(store, access, ref, slot, EndReason.Swapped);
        return set.forget(abilityId);
    }

    /**
     * Drops {@code source}'s claim on every ability it granted; an ability left with no claim at all is
     * forgotten (its casts end first). One also learned without a claim (a command, a book) had none to
     * begin with and is untouched. @return how many were forgotten
     */
    public static int revokeAll(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String source)
    {
        AbilitySet set = Progression.currentSet(store, access, ref);
        if (set == null) return 0;
        java.util.List<String> drop = new java.util.ArrayList<>();
        for (int i = 0; i < set.count(); i++)
        {
            AbilitySet.Instance inst = set.get(i);
            int at = java.util.Arrays.asList(inst.claims).indexOf(source);
            if (at < 0) continue;
            String[] next = new String[inst.claims.length - 1];
            for (int a = 0, b = 0; a < inst.claims.length; a++)
            {
                if (a != at) next[b++] = inst.claims[a];
            }
            inst.claims = next;
            if (next.length == 0) drop.add(inst.id);
        }
        for (String id : drop)
        {
            Casts.endAbility(store, access, ref, set.slotOf(id), EndReason.Swapped);
            set.forget(id);
        }
        return drop.size();
    }

    public static boolean revoke(Store<EntityStore> store, Ref<EntityStore> ref, String abilityId)
    {
        AbilitySet set = store.getComponent(ref, Ability7.abilitySetType());
        if (set == null) return false;
        Casts.endAll(store, store, ref, EndReason.Swapped);
        return set.forget(abilityId);
    }

    /** Raising runs {@code OnLevelUp} per level crossed and the level-up notices; lowering runs nothing. */
    public static boolean setLevel(Store<EntityStore> store, Ref<EntityStore> ref, String abilityId, int level) {
        return Progression.setLevel(store, store, ref, abilityId, level);
    }

    /** Experience to a learned ability, levelling it as far as it covers. @return levels gained, or -1 when it is not learned */
    public static int grantXp(Store<EntityStore> store, Ref<EntityStore> ref, String abilityId, float amount)
    {
        AbilitySet set = store.getComponent(ref, Ability7.abilitySetType());
        int slot = set != null ? set.slotOf(abilityId) : -1;
        return slot < 0 ? -1 : Progression.grantXp(store, store, ref, set, slot, amount);
    }

    /** Counts as having been on the receiving end of an ability ({@code Witnessed} requirements). */
    public static boolean witness(Store<EntityStore> store, Ref<EntityStore> ref, String abilityId, int times) {
        return Progression.witness(store, store, ref, abilityId, A7AbilityAsset.getAssetMap().getIndex(abilityId), Math.max(1, times), false);
    }

    /** Raises a named unlock trigger ({@code NearDeath}, or a host's own). */
    public static void trigger(Store<EntityStore> store, Ref<EntityStore> ref, String trigger) {
        Progression.trigger(store, store, ref, trigger);
    }

    /** Whether an Ability7 modifier of this id is loaded. */
    public static boolean hasModifier(@Nullable String modifierId)
    {
        if (modifierId == null || A7ModifierAsset.getAssetMap() == null) return false;
        int index = A7ModifierAsset.getAssetMap().getIndex(modifierId);
        return index >= 0 && index != Integer.MIN_VALUE;
    }

    /**
     * {@link #setModifier(Store, Ref, String, int)} from inside a system tick: the set is ensured through {@code access}
     * (a command buffer), never added on the raw store. Taking a modifier off an entity with no set is a no-op.
     */
    public static int setModifier(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String modifierId, int stacks)
    {
        if (!hasModifier(modifierId)) return -1;
        CompiledModifier cm = Ability7.definitions().modifier(A7ModifierAsset.getAssetMap().getIndex(modifierId));
        int cap = cm != null ? cm.maxStacks : 1;
        AbilitySet set = stacks > 0 ? Progression.ensureSet(store, access, ref) : access.getComponent(ref, Ability7.abilitySetType());
        if (set == null) return -1;
        int held = set.setModifierStacks(modifierId, Math.min(stacks, cap));
        Bake.bake(set);
        return held;
    }

    /** Sets a modifier's stacks (capped at its MaxStacks); 0 removes it. @return the stacks now held, or -1 for an unknown modifier */
    public static int setModifier(Store<EntityStore> store, Ref<EntityStore> ref, String modifierId, int stacks)
    {
        int index = A7ModifierAsset.getAssetMap().getIndex(modifierId);
        if (index < 0 || index == Integer.MIN_VALUE) return -1;
        CompiledModifier cm = Ability7.definitions().modifier(index);
        int cap = cm != null ? cm.maxStacks : 1;
        AbilitySet set = ensure(store, ref);
        int held = set.setModifierStacks(modifierId, Math.min(stacks, cap));
        Bake.bake(set);
        return held;
    }

    public static Casts.Refusal press(Store<EntityStore> store, Ref<EntityStore> ref, String abilityId, @Nullable String move) {
        return Casts.press(store, store, ref, abilityId, move, CastState.DRIVER_SERVER);
    }

    /** Lets go of the key: releases a charge, or stops a held or toggled move that is Active. */
    public static boolean release(Store<EntityStore> store, Ref<EntityStore> ref, int lane)
    {
        CastState cast = store.getComponent(ref, Ability7.castStateType());
        if (cast != null && cast.lane(lane).phase == CastState.ACTIVE)
        {
            Casts.stop(store, store, ref, lane);
            return true;
        }
        return Casts.release(store, store, ref, lane, -1);
    }

    public static void cancel(Store<EntityStore> store, Ref<EntityStore> ref, int lane) {
        Casts.cancel(store, store, ref, lane);
    }
}
