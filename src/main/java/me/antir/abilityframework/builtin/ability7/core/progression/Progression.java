package me.antir.abilityframework.builtin.ability7.core.progression;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.asset.A7AbilityAsset;
import me.antir.abilityframework.builtin.ability7.compile.CompiledAbility;
import me.antir.abilityframework.builtin.ability7.component.AbilityProgress;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.component.CastState;
import me.antir.abilityframework.builtin.ability7.compile.CompiledProgression;
import me.antir.abilityframework.builtin.ability7.runtime.Casts;
import me.antir.abilityframework.builtin.ability7.component.Owned;
import me.antir.abilityframework.builtin.ability7.component.OwnedRoster;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.runtime.A7World;
import me.antir.abilityframework.builtin.ability7.runtime.Bake;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.Hook;

import javax.annotation.Nullable;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The one funnel for learning, experience, levels, sightings and triggers. Commands, ops,
 * interactions, the experience systems and the skill-tree bridge all come through here, so the
 * ability's hooks, the notices, the listeners and the unlock check happen the same way whichever
 * door it was.
 *
 * <ul>
 *     <li>Learning runs {@code OnLearned} once (a rejoin loads the set and runs nothing).</li>
 *     <li>Experience climbs the ability's {@code XpToNext} curve; each level crossed runs
 *     {@code OnLevelUp} with {@code Level} = the level reached. At the max level it stops.</li>
 *     <li>Only entities carrying {@link AbilityProgress} (players) earn from play ({@link #tap});
 *     the ops, commands and interactions grant to anyone.</li>
 * </ul>
 *
 * Every entry takes the store and an accessor: outside a tick both are the store; inside one the
 * accessor is the tick's command buffer and nothing here makes a structural write through the store.
 */
public final class Progression
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    /** How deep progression may nest (a level-up hook granting experience that levels another ability...). */
    private static final int MAX_DEPTH = 3;
    private static final ThreadLocal<int[]> DEPTH = ThreadLocal.withInitial(() -> new int[1]);
    private static final List<ProgressListener> LISTENERS = new CopyOnWriteArrayList<>();

    /** The trigger the near-death watch raises. */
    public static final String NEAR_DEATH = "NearDeath";

    private Progression() {}

    public static void listen(ProgressListener listener) {
        LISTENERS.add(listener);
    }

    // ======================== SETS ========================
    /**
     * The entity's set, made when missing. Through a store (outside a tick) it is added at once; through
     * a command buffer it is queued as a put, and every later caller this tick gets the same pending
     * instance, so their writes all land.
     */
    public static AbilitySet ensureSet(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref)
    {
        AbilitySet set = currentSet(store, access, ref);
        if (set != null) return set;
        set = new AbilitySet();
        if (access instanceof CommandBuffer<EntityStore> commands)
        {
            commands.putComponent(ref, Ability7.abilitySetType(), set);
            if (commands.getComponent(ref, Ability7.castStateType()) == null) commands.putComponent(ref, Ability7.castStateType(), new CastState());
            store.getResource(Ability7.worldType()).pendingSet(ref, set, store.getExternalData().getWorld().getTick());
        }
        else
        {
            store.addComponent(ref, Ability7.abilitySetType(), set);
            if (store.getComponent(ref, Ability7.castStateType()) == null) store.addComponent(ref, Ability7.castStateType(), new CastState());
        }
        return set;
    }

    /** The entity's set, including one queued this tick; null when it has none. */
    @Nullable
    public static AbilitySet currentSet(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref)
    {
        AbilitySet set = access.getComponent(ref, Ability7.abilitySetType());
        if (set != null) return set;
        return store.getResource(Ability7.worldType()).pendingSet(ref, store.getExternalData().getWorld().getTick());
    }

    // ======================== LEARNING ========================
    /**
     * Learns an ability, bypassing its {@code Unlock}. An ability already learned is left as it is.
     *
     * @param reason shown with the learn notice (an unlock's {@code Message}), or null
     * @return its slot in the set, or -2 when no such ability exists
     */
    public static int learn(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                            String abilityId, int level, boolean equip, @Nullable String reason)
    {
        int index = A7AbilityAsset.getAssetMap().getIndex(abilityId);
        if (index < 0 || index == Integer.MIN_VALUE) return -2;
        // An Abstract parent never compiles: learning it would leave a row nothing can cast.
        A7AbilityAsset asset = A7AbilityAsset.getAssetMap().getAsset(index);
        if (asset == null || asset.isAbstract()) return -2;
        AbilitySet set = ensureSet(store, access, ref);
        boolean fresh = set.slotOf(abilityId) < 0;
        int slot = set.learn(abilityId, level);
        Bake.bake(set);
        if (equip) set.equip(abilityId, -1, Ability7.config().loadoutTotal());
        if (!fresh || !enter()) return slot;
        try
        {
            AbilitySet.Instance inst = set.get(slot);
            if (inst.resolved != null) runHook(store, access, ref, set, slot, inst.resolved.progression.onLearned, inst.level);
            ProgressNotices.learned(access, ref, inst, reason);
            for (ProgressListener l : LISTENERS) l.learned(store, access, ref, abilityId, inst.level);
            Unlocks.check(store, access, ref, null);
        }
        finally
        {
            exit();
        }
        return slot;
    }

    // ======================== EXPERIENCE ========================
    /** Experience from {@code level} to the next, on the ability's curve (never below 1). */
    public static float xpToNext(CompiledAbility ab, AbilitySet.Instance inst, int level) {
        return Math.max(1f, ab.progression.xpToNext.eval(Bake.envAt(inst.params, level)));
    }

    /**
     * Pays experience to one learned ability, climbing as many levels as it covers.
     *
     * @return levels gained
     */
    public static int grantXp(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                              AbilitySet set, int slot, float amount)
    {
        if (!(amount > 0f) || slot < 0 || slot >= set.count()) return 0;
        AbilitySet.Instance inst = set.get(slot);
        if (!inst.isReady()) Bake.bake(set);
        CompiledAbility ab = inst.resolved;
        if (ab == null || inst.level >= ab.maxLevel) return 0;

        inst.xp += amount;
        int from = inst.level, to = from;
        float need = xpToNext(ab, inst, to);
        while (to < ab.maxLevel && inst.xp >= need)
        {
            inst.xp -= need;
            to++;
            if (to < ab.maxLevel) need = xpToNext(ab, inst, to);
        }
        if (to >= ab.maxLevel) inst.xp = 0f;

        ProgressNotices.queueXp(inst, amount, store.getExternalData().getWorld().getTick(), Math.max(1, store.getExternalData().getWorld().getTps()));
        for (ProgressListener l : LISTENERS) l.experience(store, access, ref, inst.id, amount);
        if (to > from) raise(store, access, ref, set, slot, from, to);
        return to - from;
    }

    /** {@link #grantXp} by id; nothing when the ability is not learned. */
    public static int grantXp(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId, float amount)
    {
        AbilitySet set = currentSet(store, access, ref);
        int slot = set != null ? set.slotOf(abilityId) : -1;
        return slot >= 0 ? grantXp(store, access, ref, set, slot, amount) : 0;
    }

    /**
     * Sets a learned ability's level. Raising runs {@code OnLevelUp} for every level crossed; lowering
     * (a command, a reset) runs nothing and clears the partial experience.
     *
     * @return false when it is not learned
     */
    public static boolean setLevel(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId, int level)
    {
        AbilitySet set = currentSet(store, access, ref);
        int slot = set != null ? set.slotOf(abilityId) : -1;
        if (slot < 0) return false;
        AbilitySet.Instance inst = set.get(slot);
        if (!inst.isReady()) Bake.bake(set);
        int max = inst.resolved != null ? inst.resolved.maxLevel : Integer.MAX_VALUE;
        int target = Math.max(1, Math.min(level, max));
        if (target > inst.level) raise(store, access, ref, set, slot, inst.level, target);
        else if (target < inst.level)
        {
            inst.xp = 0f;
            set.setLevel(slot, target);
            Bake.bake(set);
        }
        return true;
    }

    /** Adds levels to a learned ability (never lowers). @return false when it is not learned */
    public static boolean grantLevels(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId, int levels)
    {
        AbilitySet set = currentSet(store, access, ref);
        int slot = set != null ? set.slotOf(abilityId) : -1;
        if (slot < 0) return false;
        return levels <= 0 || setLevel(store, access, ref, abilityId, set.get(slot).level + levels);
    }

    private static void raise(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                              AbilitySet set, int slot, int from, int to)
    {
        set.setLevel(slot, to);
        Bake.bake(set);
        AbilitySet.Instance inst = set.get(slot);
        if (!enter()) return;
        try
        {
            CompiledAbility ab = inst.resolved;
            if (ab != null && !ab.progression.onLevelUp.isEmpty())
            {
                for (int level = from + 1; level <= to; level++) runHook(store, access, ref, set, slot, ab.progression.onLevelUp, level);
            }
            if (ab != null) shareLevels(store, access, ref, set, slot, ab, from, to);
            ProgressNotices.levelUp(access, ref, inst, to);
            for (ProgressListener l : LISTENERS) l.levelUp(store, access, ref, inst.id, from, to);
            Unlocks.check(store, access, ref, null);
        }
        finally
        {
            exit();
        }
    }

    // ======================== TAPS ========================
    /**
     * Play paid one ability for a moment ({@link XpKinds}); {@code hit} is what {@code Hit.Amount} reads.
     * Only an entity carrying {@link AbilityProgress} earns this way.
     */
    public static void tap(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                           AbilitySet set, int slot, int kind, float hit)
    {
        if (slot < 0 || slot >= set.count()) return;
        AbilitySet.Instance inst = set.get(slot);
        CompiledAbility ab = inst.resolved;
        if (ab == null || !ab.progression.earns(kind)) return;
        if (access.getComponent(ref, Ability7.progressType()) == null) return;
        A7World world = store.getResource(Ability7.worldType());
        if (!world.canNest()) return;
        Expr amount = ab.progression.tap(kind);
        CompiledProgression.Share[] shares = ab.progression.shares();
        float paid = 0f;
        float[] shared = new float[shares.length];
        EffectContext ctx = world.acquire();
        try
        {
            ctx.castFrame(store, access, ref, set, slot, null, null, -1);
            ctx.hit(hit, 0f, 0f, 0f);
            if (amount != null && inst.level < ab.maxLevel) paid = amount.eval(ctx);
            for (int i = 0; i < shares.length; i++) shared[i] = shares[i].kind() == kind ? shares[i].amount().eval(ctx) : 0f;
        }
        finally
        {
            world.release(ctx);
        }
        if (paid > 0f) grantXp(store, access, ref, set, slot, paid);
        for (int i = 0; i < shares.length; i++)
        {
            if (shared[i] > 0f) share(store, access, ref, set, shares[i].to(), shared[i]);
        }
    }

    /** Pays the ability's {@code On: "LevelUp"} shares once per level crossed, each with {@code Level} = that level. */
    private static void shareLevels(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                    AbilitySet set, int slot, CompiledAbility ab, int from, int to)
    {
        CompiledProgression.Share[] shares = ab.progression.shares();
        for (CompiledProgression.Share s : shares)
        {
            if (s.kind() != CompiledProgression.Share.LEVEL_UP) continue;
            for (int level = from + 1; level <= to; level++)
            {
                float amount;
                A7World world = store.getResource(Ability7.worldType());
                EffectContext ctx = world.acquire();
                try
                {
                    ctx.castFrame(store, access, ref, set, slot, null, null, -1);
                    ctx.level = level;
                    amount = s.amount().eval(ctx);
                }
                finally
                {
                    world.release(ctx);
                }
                if (amount > 0f) share(store, access, ref, set, s.to(), amount);
            }
        }
    }

    /**
     * Experience another ability (learned, by id) or a host's track ({@code AbilityExtensions.xpTrack}: a
     * technique, a family) earns from this one's moment.
     */
    public static void share(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, AbilitySet set, String to, float amount)
    {
        int other = set.slotOf(to);
        if (other >= 0) grantXp(store, access, ref, set, other, amount);
        else if (!Ability7.extensions().routeXp(store, access, ref, to, amount)) Casts.trace("experience share to %s: no such ability learned, no host track", to);
    }

    /** Every learned ability that earns from {@code kind} ({@code Damaged}: a hit names none of them). */
    public static void tapAll(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, AbilitySet set, int kind, float hit)
    {
        for (int i = 0; i < set.count(); i++)
        {
            CompiledAbility ab = set.get(i).resolved;
            if (ab != null && ab.progression.earns(kind)) tap(store, access, ref, set, i, kind, hit);
        }
    }

    // ======================== WITNESSING ========================
    /**
     * An ability cast by {@code source} landed on {@code ref}. It counts only from someone else: not
     * the entity's own ability, not one of its own owned entities.
     */
    public static void witnessedBy(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                   @Nullable Ref<EntityStore> source, int abilityIndex)
    {
        if (abilityIndex < 0 || ref == null || !ref.isValid()) return;
        if (source != null && (OwnedRoster.same(ref, source) || ownedBy(access, source, ref))) return;
        if (access.getComponent(ref, Ability7.progressType()) == null) return;
        A7AbilityAsset asset = A7AbilityAsset.getAssetMap().getAsset(abilityIndex);
        if (asset == null || asset.isUnknown()) return;
        witness(store, access, ref, asset.getId(), abilityIndex, 1, true);
    }

    /**
     * Counts sightings of an ability. A natural one (it happened) counts once per
     * {@code WitnessCooldownSeconds}; a granted one (the {@code Witness} op, an item, {@code /a7 witness}) always counts.
     *
     * @return false when the entity keeps no progress, or the sighting was inside the cooldown
     */
    public static boolean witness(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                  String abilityId, int abilityIndex, int times, boolean natural)
    {
        AbilityProgress progress = access.getComponent(ref, Ability7.progressType());
        if (progress == null) return false;
        long now = store.getExternalData().getWorld().getTick();
        int tps = Math.max(1, store.getExternalData().getWorld().getTps());
        long cooldown = natural ? Math.round(Ability7.config().progression().witnessCooldownSeconds() * tps) : 0L;
        if (!progress.witness(abilityId, natural ? abilityIndex : -1, times, now, cooldown)) return false;
        if (!enter()) return true;
        try
        {
            AbilitySet set = currentSet(store, access, ref);
            int slot = set != null ? set.slotOf(abilityId) : -1;
            if (slot >= 0) tap(store, access, ref, set, slot, XpKinds.WITNESSED, 0f);
            for (ProgressListener l : LISTENERS) l.witnessed(store, access, ref, abilityId, progress.witnessed(abilityId));
            Unlocks.check(store, access, ref, null);
        }
        finally
        {
            exit();
        }
        return true;
    }

    // ======================== TRIGGERS ========================
    /** Raises a named moment ({@code NearDeath}, or a host's own): the {@code Unlock} gates waiting on it are checked. */
    public static void trigger(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String name)
    {
        if (ref == null || !ref.isValid() || !enter()) return;
        try
        {
            for (ProgressListener l : LISTENERS) l.triggered(store, access, ref, name);
            Unlocks.check(store, access, ref, name);
        }
        finally
        {
            exit();
        }
    }

    // ======================== SHARED ========================
    /** Whether {@code entity} is an owned entity of {@code owner} (a summon, a construct). */
    public static boolean ownedBy(ComponentAccessor<EntityStore> access, Ref<EntityStore> entity, Ref<EntityStore> owner)
    {
        if (entity == null || !entity.isValid()) return false;
        Owned o = access.getComponent(entity, Ability7.ownedType());
        return o != null && OwnedRoster.same(o.ownerRef, owner);
    }

    /** Runs a progression hook in the ability's frame, outside any cast, with {@code Level} = {@code level}. */
    private static void runHook(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                AbilitySet set, int slot, Hook hook, int level)
    {
        if (hook.isEmpty()) return;
        A7World world = store.getResource(Ability7.worldType());
        if (!world.canNest())
        {
            LOGGER.atWarning().log("[ability7] progression hook of %s skipped: hooks nested too deep", set.get(slot).id);
            return;
        }
        EffectContext ctx = world.acquire();
        try
        {
            ctx.castFrame(store, access, ref, set, slot, null, null, -1);
            ctx.level = level;
            ctx.clearTargets();
            hook.run(ctx);
        }
        catch (RuntimeException e)
        {
            LOGGER.atWarning().withCause(e).log("[ability7] progression hook of %s failed", set.get(slot).id);
        }
        finally
        {
            world.release(ctx);
        }
    }

    private static boolean enter()
    {
        int[] depth = DEPTH.get();
        if (depth[0] >= MAX_DEPTH)
        {
            LOGGER.atWarning().log("[ability7] progression nested %d deep (a level-up hook feeding itself?); stopping", depth[0]);
            return false;
        }
        depth[0]++;
        return true;
    }

    private static void exit() {
        DEPTH.get()[0]--;
    }
}
