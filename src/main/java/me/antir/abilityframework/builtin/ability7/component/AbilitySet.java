package me.antir.abilityframework.builtin.ability7.component;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.compile.CompiledAbility;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * Everything a caster knows (D10): one {@link Instance} per LEARNED ability, the LOADOUT (which
 * learned abilities are equipped, so their moves claim keys), and the modifiers in force. Learning
 * takes no loadout room; only equipped abilities are bound to input. Persisted by id and name (ids,
 * levels, xp, vars by name, loadout ids, modifier ids and stacks); everything else is transient and
 * rebuilt by the bake.
 *
 * <p>The bake ({@code BakeSystem}) runs only for dirty instances: on learning, removal, stack change,
 * level change or asset reload. A runtime read is then an array load.
 */
public final class AbilitySet implements Component<EntityStore>
{
    public static final int DIRTY_BAKE = 1;
    public static final int DIRTY_BIND = 2;

    private static final BuilderCodec<Instance> INSTANCE_CODEC = BuilderCodec.builder(Instance.class, Instance::new)
        .append(new KeyedCodec<>("Id", Codec.STRING), (i, v) -> i.id = v, i -> i.id).add()
        .append(new KeyedCodec<>("Level", Codec.INTEGER), (i, v) -> i.level = v, i -> i.level).add()
        .append(new KeyedCodec<>("Xp", Codec.FLOAT), (i, v) -> i.xp = v, i -> i.xp).add()
        .append(new KeyedCodec<>("Bound", Codec.BOOLEAN), (i, v) -> i.legacyBound = v, i -> null)
        .documentation("Legacy (before the loadout): read once to fill an empty loadout, never written.").add()
        .append(new KeyedCodec<>("Vars", new MapCodec<>(Codec.FLOAT, HashMap::new, false)), (i, v) -> i.savedVars = v, Instance::varsByName).add()
        .append(new KeyedCodec<>("Decks", new MapCodec<>(Codec.STRING_ARRAY, HashMap::new, false)), (i, v) -> i.decks = v, i -> i.decks.isEmpty() ? null : i.decks)
        .documentation("Cards the player put in each of this ability's decks (a Chain's Deck) by slot, \"\" = empty; the press patterns under Specials as \"L L H=CardId\". With DecksPerMode the keys are Mode.Deck.").add()
        .append(new KeyedCodec<>("Claims", Codec.STRING_ARRAY), (i, v) -> i.claims = v != null ? v : new String[0], i -> i.claims.length == 0 ? null : i.claims)
        .documentation("Who granted it (an archetype, a skill node), so each can take back only what it gave. Learned with no claim (a command, a book): nothing revokes it by source.").add()
        .build();

    private static final BuilderCodec<Granted> GRANTED_CODEC = BuilderCodec.builder(Granted.class, Granted::new)
        .append(new KeyedCodec<>("Id", Codec.STRING), (g, v) -> g.id = v, g -> g.id).add()
        .append(new KeyedCodec<>("Stacks", Codec.INTEGER), (g, v) -> g.stacks = v, g -> g.stacks).add()
        .build();

    public static final BuilderCodec<AbilitySet> CODEC = BuilderCodec.builder(AbilitySet.class, AbilitySet::new)
        .append(new KeyedCodec<>("Abilities", new ArrayCodec<>(INSTANCE_CODEC, Instance[]::new)), (s, v) -> s.setInstances(v), AbilitySet::persistedInstances).add()
        .append(new KeyedCodec<>("Loadout", Codec.STRING_ARRAY), (s, v) -> s.loadout = v, s -> s.loadout)
        .documentation("Equipped ability ids by loadout slot; empty string = empty slot.").add()
        .append(new KeyedCodec<>("Bar", Codec.INTEGER), (s, v) -> s.bar = v != null ? Math.max(0, v) : 0, s -> s.bar)
        .documentation("The active loadout bar: only its abilities bind keys, and the slot keys press its slots.").add()
        .append(new KeyedCodec<>("Modifiers", new ArrayCodec<>(GRANTED_CODEC, Granted[]::new)), (s, v) -> s.setModifiers(v), AbilitySet::persistedModifiers).add()
        .afterDecode(AbilitySet::afterDecode)
        .build();

    private Instance[] instances = new Instance[0];
    private int count;
    /** Equipped ability ids by slot; "" = empty. Sized on first use to the config's LoadoutSize. */
    @Nullable
    private String[] loadout;
    /** The active loadout bar (config Bars); the slot keys press its slots and only its abilities bind keys. */
    private int bar;
    private Granted[] modifiers = new Granted[0];
    private int modifierCount;
    /** Bumped on every modifier change; the bake compares it per instance. */
    private int modifierEpoch;
    private int dirty = DIRTY_BAKE | DIRTY_BIND;
    /** Earliest tick a key's denied/ready state may flip; the binder rechecks then. */
    public long nextBindTick;
    /** The held item id the binder last bound against (HeldKeys); a different one rebinds. Not saved. */
    public String boundHeld;
    /** Definitions generation this set was baked against; a reload bumps it and forces a full rebake. */
    public int generation = -1;
    /**
     * The loadout slot whose ability the non-slot keys run ({@code FocusKeys}), or -1. Not saved: a
     * rejoin starts with nothing focused, so no mouse button arrives already aimed at a technique.
     */
    public int focus = -1;
    /** The slot key last pressed while focusing, and when, for the second tap that puts it down. */
    public int focusTapKey = -1;
    public long focusTapTick;
    /**
     * A tap of the focused slot key, waiting out the tap window to show it was a tap (put the ability down)
     * and not a hold (a chant) or the first half of a double tap. -1 when none is pending.
     */
    public int defocusSlot = -1;
    public long defocusAt;
    /**
     * From this tick the pending tap may settle before {@code defocusAt}: a slot key whose move presses at once has no
     * release step, so a cast already over shows it was a tap. {@code Long.MAX_VALUE} waits the whole window.
     */
    public long defocusEarly = Long.MAX_VALUE;
    /**
     * A slot key press that focused its ability, -1 when none. At {@code leaseAt} the press is judged: a slot key move
     * running then makes it a hold ({@code leaseHeld}), and the focus is put down once the ability has nothing running;
     * nothing running means it was a tap, and the focus stays.
     */
    public int leaseSlot = -1;
    public long leaseAt;
    public boolean leaseHeld;
    /** The instance slot last seen focused, -1 for none: when the focus moves off it, its {@code Focus.OnLeave} runs. */
    public int focusedInstance = -1;

    /** Focuses a loadout slot (-1 for none). @return whether it changed */
    public boolean focus(int loadoutSlot)
    {
        if (focus == loadoutSlot) return false;
        focus = loadoutSlot;
        markDirty(DIRTY_BIND);
        return true;
    }

    // ======================== INSTANCES (learned) ========================
    public int count() {
        return count;
    }

    public Instance get(int slot) {
        return instances[slot];
    }

    /** Slot of an ability by id, or -1. */
    public int slotOf(String id)
    {
        for (int i = 0; i < count; i++)
        {
            if (instances[i].id.equals(id)) return i;
        }
        return -1;
    }

    /** Slot of an ability by asset index, or -1. */
    public int slotOf(int abilityIndex)
    {
        for (int i = 0; i < count; i++)
        {
            if (instances[i].abilityIndex == abilityIndex) return i;
        }
        return -1;
    }

    /** Learns an ability (no loadout room taken). @return the instance's slot; an existing one is kept as is */
    public int learn(String id, int level)
    {
        int existing = slotOf(id);
        if (existing >= 0) return existing;
        if (count == instances.length) instances = Arrays.copyOf(instances, Math.max(4, count * 2));
        Instance inst = new Instance();
        inst.id = id;
        inst.level = Math.max(1, level);
        inst.dirty = true;
        instances[count] = inst;
        markDirty(DIRTY_BAKE | DIRTY_BIND);
        return count++;
    }

    /** Forgets an ability, unequipping it. */
    public boolean forget(String id)
    {
        int slot = slotOf(id);
        if (slot < 0) return false;
        unequip(id);
        System.arraycopy(instances, slot + 1, instances, slot, count - slot - 1);
        instances[--count] = null;
        markDirty(DIRTY_BIND);
        return true;
    }

    public void setLevel(int slot, int level)
    {
        Instance inst = instances[slot];
        if (inst.level == level) return;
        inst.level = Math.max(1, level);
        inst.dirty = true;
        markDirty(DIRTY_BAKE | DIRTY_BIND);
    }

    // ======================== LOADOUT (equipped) ========================
    /** The active bar. */
    public int bar()
    {
        int bars = me.antir.abilityframework.builtin.ability7.Ability7.config().barCount();
        return bar >= 0 && bar < bars ? bar : 0;
    }

    /**
     * Makes {@code next} the active bar (wrapped into range): its abilities bind, every other bar's stop, and the
     * focus is dropped, since it named a slot of the bar being put away. @return whether it changed
     */
    public boolean setBar(int next)
    {
        int bars = me.antir.abilityframework.builtin.ability7.Ability7.config().barCount();
        int wrapped = ((next % bars) + bars) % bars;
        if (wrapped == bar()) return false;
        bar = wrapped;
        focus = -1;
        defocusSlot = -1;
        leaseSlot = -1;
        refreshEquipped();
        markDirty(DIRTY_BIND);
        return true;
    }

    /** The absolute loadout slot of slot {@code k} on the active bar. */
    public int activeSlot(int k) {
        return bar() * me.antir.abilityframework.builtin.ability7.Ability7.config().loadoutSize() + k;
    }

    /** The loadout, sized to {@code size} (grown or trimmed; trimmed slots unequip). */
    public String[] loadout(int size)
    {
        if (loadout == null) loadout = new String[0];
        if (loadout.length != size)
        {
            String[] next = Arrays.copyOf(loadout, size);
            for (int i = loadout.length; i < size; i++) next[i] = "";
            loadout = next;
            refreshEquipped();
        }
        return loadout;
    }

    /** The loadout slot holding this ability, or -1. */
    public int loadoutSlotOf(String id)
    {
        if (loadout == null) return -1;
        for (int i = 0; i < loadout.length; i++)
        {
            if (id.equals(loadout[i])) return i;
        }
        return -1;
    }

    /**
     * Equips a learned ability. {@code slot < 0} takes the first empty slot.
     *
     * @return the loadout slot, or -1 when it is not learned or there is no room
     */
    public int equip(String id, int slot, int size)
    {
        int learned = slotOf(id);
        if (learned < 0) return -1;
        String[] l = loadout(size);
        int at = loadoutSlotOf(id);
        if (at >= 0 && (slot < 0 || slot == at)) return at;
        var config = me.antir.abilityframework.builtin.ability7.Ability7.config();
        var bars = config.bars();
        String[] labels = instances[learned].resolved != null ? instances[learned].resolved.labels : null;
        if (slot < 0)
        {
            // The first free slot on the first bar that accepts it, in bar order.
            for (int i = 0; i < l.length && slot < 0; i++)
            {
                int b = config.barOf(i);
                if (b < bars.length && !bars[b].accepts(labels)) continue;
                if (l[i] == null || l[i].isEmpty()) slot = i;
            }
            if (slot < 0) return -1;
        }
        if (slot >= l.length) return -1;
        int b = config.barOf(slot);
        if (b < bars.length && !bars[b].accepts(labels)) return -1;
        if (at >= 0) l[at] = "";
        l[slot] = id;
        refreshEquipped();
        markDirty(DIRTY_BIND);
        return slot;
    }

    public boolean unequip(String id)
    {
        int at = loadoutSlotOf(id);
        if (at < 0) return false;
        loadout[at] = "";
        refreshEquipped();
        markDirty(DIRTY_BIND);
        return true;
    }

    private void refreshEquipped()
    {
        // Equipped = on the ACTIVE bar: an ability on a bar that is put away binds no key, as gen-4's bars did.
        var config = me.antir.abilityframework.builtin.ability7.Ability7.config();
        int active = bar();
        for (int i = 0; i < count; i++)
        {
            int at = loadoutSlotOf(instances[i].id);
            instances[i].equipped = at >= 0 && config.barOf(at) == active;
        }
    }

    // ======================== MODIFIERS ========================
    public int modifierCount() {
        return modifierCount;
    }

    public Granted modifier(int i) {
        return modifiers[i];
    }

    public int modifierEpoch() {
        return modifierEpoch;
    }

    /** Adds stacks (capped by the caller); 0 or less removes the modifier. @return the new stack count */
    public int setModifierStacks(String id, int stacks)
    {
        for (int i = 0; i < modifierCount; i++)
        {
            if (!modifiers[i].id.equals(id)) continue;
            if (stacks <= 0)
            {
                System.arraycopy(modifiers, i + 1, modifiers, i, modifierCount - i - 1);
                modifiers[--modifierCount] = null;
            }
            else modifiers[i].stacks = stacks;
            modifiersChanged();
            return Math.max(0, stacks);
        }
        if (stacks <= 0) return 0;
        if (modifierCount == modifiers.length) modifiers = Arrays.copyOf(modifiers, Math.max(4, modifierCount * 2));
        Granted g = new Granted();
        g.id = id;
        g.stacks = stacks;
        g.index = -1;
        modifiers[modifierCount++] = g;
        modifiersChanged();
        return stacks;
    }

    public int stacksOf(String id)
    {
        for (int i = 0; i < modifierCount; i++)
        {
            if (modifiers[i].id.equals(id)) return modifiers[i].stacks;
        }
        return 0;
    }

    private void modifiersChanged()
    {
        modifierEpoch++;
        for (int i = 0; i < count; i++) instances[i].dirty = true;
        markDirty(DIRTY_BAKE | DIRTY_BIND);
    }

    /** Asset reload: everything rebakes and re-resolves. */
    public void invalidateAll()
    {
        for (int i = 0; i < count; i++)
        {
            instances[i].dirty = true;
            instances[i].resolved = null;
        }
        for (int i = 0; i < modifierCount; i++) modifiers[i].index = -1;
        markDirty(DIRTY_BAKE | DIRTY_BIND);
    }

    // ======================== DIRTY ========================
    public boolean isDirty(int flag) {
        return (dirty & flag) != 0;
    }

    public void markDirty(int flag) {
        dirty |= flag;
    }

    public void clearDirty(int flag) {
        dirty &= ~flag;
    }

    // ======================== PERSISTENCE ========================
    private void setInstances(Instance[] loaded)
    {
        instances = loaded != null ? loaded : new Instance[0];
        count = instances.length;
        for (int i = 0; i < count; i++) instances[i].dirty = true;
        dirty = DIRTY_BAKE | DIRTY_BIND;
    }

    /** Saves from before the loadout carried a per-ability Bound flag: those fill an empty loadout once. */
    private void afterDecode()
    {
        boolean empty = loadout == null || Arrays.stream(loadout).allMatch(s -> s == null || s.isEmpty());
        if (empty)
        {
            java.util.List<String> bound = new java.util.ArrayList<>();
            for (int i = 0; i < count; i++)
            {
                if (Boolean.TRUE.equals(instances[i].legacyBound)) bound.add(instances[i].id);
            }
            if (!bound.isEmpty()) loadout = bound.toArray(String[]::new);
        }
        for (int i = 0; i < count; i++) instances[i].legacyBound = null;
        refreshEquipped();
    }

    private Instance[] persistedInstances() {
        return Arrays.copyOf(instances, count);
    }

    private void setModifiers(Granted[] loaded)
    {
        modifiers = loaded != null ? loaded : new Granted[0];
        modifierCount = modifiers.length;
        for (int i = 0; i < modifierCount; i++) modifiers[i].index = -1;
    }

    private Granted[] persistedModifiers() {
        return Arrays.copyOf(modifiers, modifierCount);
    }

    @Override
    public Component<EntityStore> clone()
    {
        AbilitySet copy = new AbilitySet();
        copy.instances = new Instance[count];
        for (int i = 0; i < count; i++) copy.instances[i] = instances[i].copy();
        copy.count = count;
        copy.loadout = loadout != null ? loadout.clone() : null;
        copy.bar = bar;
        copy.modifiers = new Granted[modifierCount];
        for (int i = 0; i < modifierCount; i++)
        {
            Granted g = new Granted();
            g.id = modifiers[i].id;
            g.stacks = modifiers[i].stacks;
            g.index = -1;
            copy.modifiers[i] = g;
        }
        copy.modifierCount = modifierCount;
        copy.refreshEquipped();
        copy.dirty = DIRTY_BAKE | DIRTY_BIND;
        return copy;
    }

    /** One learned ability. Persisted fields first; the rest is the bake's output. */
    public static final class Instance
    {
        public String id = "";
        public int level = 1;
        public float xp;
        @Nullable
        Boolean legacyBound;
        @Nullable
        Map<String, Float> savedVars;
        /** Deck name to card ability ids by slot ("" = empty). A deck not here plays its Chain's Default. */
        public Map<String, String[]> decks = new HashMap<>();
        /** Sources that granted it ({@code Ability7Api.learn} with a source); empty for an unclaimed learn. */
        public String[] claims = new String[0];

        // ---- transient ----
        /** In the loadout: its moves claim their keys. */
        public boolean equipped;
        public int abilityIndex = -1;
        @Nullable
        public CompiledAbility resolved;
        public float[] params = new float[0];
        public float[] vars = new float[0];
        /** Per var: tick it last changed (decay waits DecayDelay after it). */
        public long[] varTouched = new long[0];
        /** Remainders ops bank between runs ({@code Cooldown} with {@code Step}); not saved. */
        public float[] banks = new float[0];
        /** Per move: tick the move is ready again. */
        public long[] readyTick = new long[0];
        /** Per move: charges available in a pool, and when the next one returns. */
        public int[] poolCharges = new int[0];
        public long[] poolNextTick = new long[0];
        /** Per move: the pool's size at this level, whether an emptied pool is locked out (it refills whole), and the ticks one charge takes to return. */
        public int[] poolMax = new int[0];
        public boolean[] poolLocked = new boolean[0];
        public long[] poolTrickle = new long[0];
        /**
         * When pool recharge and var decay next have work for this instance; 0 = look now. Writers that
         * bring a recharge or a decay closer (a charge spent, a lockout pulled in, a var written) call
         * {@link #wakeUpkeep}.
         */
        public long upkeepTick;
        /** Per move: tick it last activated, for combos; 0 = never. */
        public long[] activatedTick = new long[0];
        /** Release brackets a move keeps a string for (before the first stage, then each stage). */
        public static final int CHAIN_BRACKETS = 8;
        /** Per move and bracket ({@code move * CHAIN_BRACKETS + bracket}): the Chain step it last ran and the tick it ran. */
        public int[] chainLast = new int[0];
        public long[] chainTick = new long[0];
        /** Recent press tokens for Specials (oldest first, {@code CompiledMove.TOKEN_*}), and the tick of the last; not saved. */
        public final byte[] presses = new byte[8];
        public int pressCount;
        public long pressTick;
        /** Per move: bit set = enabled. */
        public long moveEnabledMask;
        /** Per move: the timing signature the shell was generated for. */
        public int[] timingSignature = new int[0];
        @SuppressWarnings("unchecked")
        public Ref<EntityStore>[] refs = new Ref[0];
        public boolean dirty = true;
        public int bakedEpoch = -1;
        public long structuralKey = -1;
        /** Experience shown on the ability's toast: the sum since {@link #xpToastTick} went stale, and when it was last sent. */
        public float xpToast;
        public long xpToastTick;
        public long xpToastSentTick;
        public boolean xpToastDue;

        public boolean isReady() {
            return resolved != null && !dirty;
        }

        public boolean moveEnabled(int move) {
            return (moveEnabledMask & (1L << move)) != 0;
        }

        public void wakeUpkeep() {
            upkeepTick = 0L;
        }

        Map<String, Float> varsByName()
        {
            if (resolved == null) return savedVars != null ? savedVars : new HashMap<>();
            Map<String, Float> out = new HashMap<>();
            for (int i = 0; i < resolved.varNames.length && i < vars.length; i++) out.put(resolved.varNames[i], vars[i]);
            return out;
        }

        /** Vars restored from disk, consumed by the first bake. */
        @Nullable
        public Map<String, Float> takeSavedVars()
        {
            Map<String, Float> v = savedVars;
            savedVars = null;
            return v;
        }

        Instance copy()
        {
            Instance c = new Instance();
            c.id = id;
            c.level = level;
            c.xp = xp;
            c.savedVars = varsByName();
            for (Map.Entry<String, String[]> e : decks.entrySet()) c.decks.put(e.getKey(), e.getValue().clone());
            c.claims = claims.clone();
            c.dirty = true;
            return c;
        }
    }

    /** One modifier in force. */
    public static final class Granted
    {
        public String id = "";
        public int stacks = 1;
        /** Modifier asset index, resolved by the bake; -1 until then. */
        public int index = -1;
    }
}
