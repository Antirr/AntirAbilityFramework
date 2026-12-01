package me.antir.abilityframework.builtin.ability.data.leveling;

import me.antir.abilityframework.builtin.ability.api.AbilityApi;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.api.events.AbilityExperience;
import me.antir.abilityframework.builtin.ability.api.events.AbilityLevelDown;
import me.antir.abilityframework.builtin.ability.api.events.AbilityLevelUp;
import me.antir.abilityframework.builtin.ability.api.events.CastEvents;
import me.antir.abilityframework.builtin.ability.components.AbilityModsComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityStorageComponent;
import me.antir.abilityframework.builtin.ability.components.ValueOverridesComponent;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.LearnedAbility;
import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.cooldown.CooldownShapes;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityPrograms;
import me.antir.abilityframework.builtin.ability.data.registry.ModRegistry;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.builtin.ability.data.unlock.Unlocking;
import me.antir.abilityframework.builtin.ability.systems.AbilitySystems;
import me.antir.abilityframework.data.Names;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * The experience and level funnel. Taps, {@code GrantExperience}, commands and host calls all go
 * through here, so events ({@link AbilityExperience}, {@link AbilityLevelUp}, {@link AbilityLevelDown}),
 * authored {@code OnLevelUp}/{@code OnLevelDown} blocks, unlock gates and cooldown reshaping fire from
 * one place in both directions.
 *
 * <ul>
 * <li>Entry points take a {@link ComponentAccessor}; {@link CastEvents} handles store vs buffer.
 *     Content cycles (A's level-up pays B, B's pays A) are bounded by {@link #MAX_DEPTH}.</li>
 * <li>{@link #earn} runs on the damage path, so it rejects in two tiers: any loaded content declares
 *     the kind ({@link #anyDeclares}), then this entity's tap mask. The second tier is skipped for an
 *     entity carrying mods, since mod-declared taps are not in the file-derived mask.</li>
 * </ul>
 */
public final class Progression
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    /** How deep a chain of grants may cascade; a content cycle would otherwise loop the world thread. */
    private static final int MAX_DEPTH = 8;

    /** Per-thread so two worlds ticking at once cannot borrow each other's depth. */
    private static final ThreadLocal<int[]> DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    /** Every kind any loaded ability (or mod) declares a tap for, republished on each compile. */
    private static volatile long declaredKinds;

    private Progression() {}

    // ======================== COMPILE-TIME PUBLICATION ========================
    /** Replaces the process-wide kind union. Load time only, from {@code AbilityCompiler.compileAll}. */
    public static void installDeclaredKinds(long mask) {
        declaredKinds = mask;
    }

    /** Whether any loaded ability earns from this moment. */
    public static boolean anyDeclares(int kind) {
        return (declaredKinds & XpKinds.bit(kind)) != 0L;
    }

    // ======================== EARNING ========================
    /**
     * Something happened to an entity that its abilities may earn from. Free when nothing cares, so
     * raise without guarding at the call site.
     *
     * @param attributed the ability that caused the moment, or null; a tap without
     *                   {@code "By": "Any"} fires only for its own ability
     * @param magnitude  the kind's measure (damage, levels gained), or 1 for a plain occurrence
     */
    public static void earn(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                            long tick, int tps, int kind, @Nullable AbilityKey attributed, float magnitude)
    {
        long bit = XpKinds.bit(kind);
        if (bit == 0L || (declaredKinds & bit) == 0L) return;
        if (ref == null || !ref.isValid()) return;

        AbilityStorageComponent storage = access.getComponent(ref, AbilityStorageComponent.getComponentType());
        if (storage == null) return;

        // The mask and leveling column are file-derived; mod-declared taps are invisible to both, so a
        // modded entity resolves each row through its own copy.
        boolean modded = !ModRegistry.isEmpty() && access.getComponent(ref, AbilityModsComponent.getComponentType()) != null;
        if (!modded && (storage.tapMask() & bit) == 0L) return;

        // Snapshots: library writes replace these arrays, so a grant below cannot shorten this walk.
        LearnedAbility[] rows = storage.getRows();
        Leveling[] column = storage.levelingColumn();
        int count = modded ? rows.length : Math.min(rows.length, column.length);
        if (count == 0) return;

        ValueOverridesComponent overrides = access.getComponent(ref, ValueOverridesComponent.getComponentType());

        for (int i = 0; i < count; i++)
        {
            LearnedAbility row = rows[i];
            Leveling leveling = modded
                ? AbilityApi.leveling(access, ref, row.key())
                : column[i];
            if (leveling == null || (leveling.tapMask() & bit) == 0L) continue;

            for (XpTap tap : leveling.taps())
            {
                if (tap.kind() != kind) continue;
                if (!tap.anySource() && !row.is(attributed)) continue;

                float amount = tap.resolve(row.level(), overrides, tick, tps, magnitude);
                if (amount <= 0.0f) continue;

                grant(access, ref, tick, tps, tap.target() != null ? tap.target() : row.key(), amount, kind);
            }
        }
    }

    // ======================== GRANTING ========================
    /**
     * Banks experience on one ability and resolves whatever levels it buys. Experience past the cap is
     * discarded, so raising {@code MaxLevel} later does not pay out retroactively. Does nothing for an
     * ability the entity does not know (e.g. a redirect to an unearned parent) or one with no curve.
     *
     * @param kind the source moment, for the event; {@link Names#UNKNOWN} when none
     * @return levels gained
     */
    public static int grant(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                            long tick, int tps, @Nullable AbilityKey ability, float amount, int kind)
    {
        if (amount <= 0.0f || ability == null || ability.isNone()) return 0;
        if (ref == null || !ref.isValid()) return 0;

        // An ability that moved to Ability7 by the same id earns there (a gen-4 Veil paying into the A7 barrier tracks).
        if (me.antir.abilityframework.builtin.ability.npc.NpcAbility7.owns(ability.name()))
        {
            var store = access instanceof com.hypixel.hytale.component.CommandBuffer<EntityStore> cb ? cb.getStore()
                : access instanceof com.hypixel.hytale.component.Store<EntityStore> s ? s : null;
            return store != null
                ? me.antir.abilityframework.builtin.ability7.core.progression.Progression.grantXp(store, access, ref, ability.name(), amount) : 0;
        }

        AbilityStorageComponent storage = access.getComponent(ref, AbilityStorageComponent.getComponentType());
        LearnedAbility row = storage != null ? storage.getRow(ability) : null;
        if (row == null) return 0;

        Leveling leveling = AbilityApi.leveling(access, ref, row.key());
        // Refused before the event so listeners never see grants that could not land.
        if (!leveling.levels() || row.level() >= leveling.maxLevel()) return 0;

        AbilityExperience event = new AbilityExperience(row.key(), kind, amount);
        CastEvents.fire(access, ref, event);
        if (event.isCancelled()) return 0;

        float granted = event.amount();
        if (granted <= 0.0f) return 0;

        float banked = row.experience() + granted;
        int oldLevel = row.level();
        int level = oldLevel;
        while (level < leveling.maxLevel())
        {
            float needed = leveling.toNext(level);
            if (needed <= 0.0f || banked < needed) break;
            banked -= needed;
            level++;
        }
        if (level >= leveling.maxLevel()) banked = 0.0f;
        row.setExperience(banked);

        if (level == oldLevel) return 0;
        promote(access, ref, tick, tps, row, leveling, oldLevel, level);
        return level - oldLevel;
    }

    /**
     * Hands over levels outright, bypassing the curve. Same level-up contract as an earned level, but
     * no {@link AbilityExperience} fires.
     *
     * @return levels actually gained, after clamping to the cap
     */
    public static int grantLevels(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                  long tick, int tps, @Nullable AbilityKey ability, int levels)
    {
        if (levels <= 0 || ref == null || !ref.isValid()) return 0;

        AbilityStorageComponent storage = access.getComponent(ref, AbilityStorageComponent.getComponentType());
        LearnedAbility row = storage != null ? storage.getRow(ability) : null;
        return row == null ? 0 : setLevel(access, ref, tick, tps, ability, row.level() + levels);
    }

    /**
     * Takes banked experience back, the inverse of {@link #grant}. Falling back into a level puts the
     * bar at its top (where it was left when climbed). Stops at level one with an empty bar. No
     * {@link AbilityExperience} fires.
     *
     * @param amount how much to take, as a positive magnitude
     * @return levels lost
     */
    public static int drain(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                            long tick, int tps, @Nullable AbilityKey ability, float amount)
    {
        if (amount <= 0.0f || ability == null || ability.isNone()) return 0;
        if (ref == null || !ref.isValid()) return 0;

        AbilityStorageComponent storage = access.getComponent(ref, AbilityStorageComponent.getComponentType());
        LearnedAbility row = storage != null ? storage.getRow(ability) : null;
        if (row == null) return 0;

        Leveling leveling = AbilityApi.leveling(access, ref, row.key());
        if (!leveling.levels()) return 0;

        int oldLevel = row.level();
        int level = oldLevel;
        float banked = row.experience();
        float owed = amount;
        while (owed > banked && level > 1)
        {
            owed -= banked;
            level--;
            banked = leveling.toNext(level);
        }
        banked = Math.max(0.0f, banked - owed);

        row.setExperience(banked);
        if (level == oldLevel) return 0;

        demote(access, ref, tick, tps, row, leveling, oldLevel, level);
        return oldLevel - level;
    }

    /**
     * Raises an ability to a level. Never demotes (a tree re-sweep must not claw back levels); use
     * {@link #lowerLevel} for that. Reaching the cap clears banked experience.
     *
     * @return levels gained
     */
    public static int setLevel(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                               long tick, int tps, @Nullable AbilityKey ability, int targetLevel)
    {
        if (ref == null || !ref.isValid()) return 0;

        AbilityStorageComponent storage = access.getComponent(ref, AbilityStorageComponent.getComponentType());
        LearnedAbility row = storage != null ? storage.getRow(ability) : null;
        if (row == null) return 0;

        Leveling leveling = AbilityApi.leveling(access, ref, row.key());
        int level = Math.min(targetLevel, leveling.maxLevel());
        int oldLevel = row.level();
        if (level <= oldLevel) return 0;

        if (level >= leveling.maxLevel()) row.setExperience(0.0f);
        promote(access, ref, tick, tps, row, leveling, oldLevel, level);
        return level - oldLevel;
    }

    /**
     * Lowers an ability to a level (respec, curse, operator). Moves whose {@code Unlock} gate no
     * longer holds are resealed and {@code OnLevelDown} blocks run per level given back. Banked
     * experience is kept, clamped to the new level's bar.
     *
     * @param targetLevel clamped to at least one
     * @return levels lost
     */
    public static int lowerLevel(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                 long tick, int tps, @Nullable AbilityKey ability, int targetLevel)
    {
        if (ref == null || !ref.isValid()) return 0;

        AbilityStorageComponent storage = access.getComponent(ref, AbilityStorageComponent.getComponentType());
        LearnedAbility row = storage != null ? storage.getRow(ability) : null;
        if (row == null) return 0;

        int level = Math.max(1, targetLevel);
        int oldLevel = row.level();
        if (level >= oldLevel) return 0;

        Leveling leveling = AbilityApi.leveling(access, ref, row.key());
        float bar = leveling.toNext(level);
        if (bar > 0.0f && row.experience() > bar) row.setExperience(bar);

        demote(access, ref, tick, tps, row, leveling, oldLevel, level);
        return oldLevel - level;
    }

    /**
     * Moves a level up. Order matters: the row first (so hooks, gates and listeners read the new
     * level), then the event, then authored hooks, then the unlock raise last (it can add a new
     * ability to the library).
     */
    private static void promote(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick, int tps,
                                LearnedAbility row, Leveling leveling, int from, int to)
    {
        row.setLevel(to);

        guarded("level-up", row.id(), "paying", () ->
        {
            CastEvents.fire(access, ref, new AbilityLevelUp(row.key(), from, to));
            runHooks(access, ref, tick, tps, row, leveling.hooks(), from + 1, to, 1);

            // LevelUp taps are compiler-forced to redirect: a move family feeds its technique.
            if (leveling.declares(XpKinds.LEVEL_UP))
                earn(access, ref, tick, tps, XpKinds.LEVEL_UP, row.key(), to - from);

            Unlocking.raiseAbility(access, ref, tick, row.key());

            // No component version stamps the level, so the cooldown shape must be marked stale here.
            CooldownShapes.mark(access, ref);
        });
    }

    /**
     * Mirror of {@link #promote}. Moves are resealed right after the row moves, before the event and
     * hooks. Unlock gates are still raised: a gate may test a level range.
     */
    private static void demote(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick, int tps,
                               LearnedAbility row, Leveling leveling, int from, int to)
    {
        row.setLevel(to);

        guarded("level-down", row.id(), "demoting", () ->
        {
            Unlocking.resealMoves(access, ref, tick, row.key());

            CastEvents.fire(access, ref, new AbilityLevelDown(row.key(), from, to));
            // Descending, so undo hooks nest with the level-up hooks they reverse.
            runHooks(access, ref, tick, tps, row, leveling.downHooks(), from, to + 1, -1);

            Unlocking.raiseAbility(access, ref, tick, row.key());

            CooldownShapes.mark(access, ref);
        });
    }

    /** Runs a chain step under the shared depth guard, or logs and drops it at {@link #MAX_DEPTH}. */
    private static void guarded(String chain, String abilityId, String blame, Runnable step)
    {
        int[] depth = DEPTH.get();
        if (depth[0] >= MAX_DEPTH)
        {
            LOGGER.atWarning().log("progression: %s chain reached depth %d on '%s'; the rest is dropped."
                + " Two abilities are probably %s each other", chain, MAX_DEPTH, abilityId, blame);
            return;
        }

        depth[0]++;
        try
        {
            step.run();
        }
        finally
        {
            depth[0]--;
        }
    }

    // ======================== ACQUIRING ========================
    /**
     * Runs an ability's {@code OnLearned} block, only on the call that actually added the row (not a
     * second claim). A rejoin deserializes rather than learns, so state that must hold for as long as
     * the ability is owned (e.g. a HUD) also needs a login sweep.
     *
     * @param level the level the row landed at, read by the block as {@code Level}
     */
    public static void learned(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                               long tick, @Nullable AbilityKey ability, int level)
    {
        runAcquisition(access, ref, tick, ability, level, true);
    }

    /**
     * Snapshots rows declaring {@code OnRevoked} before a removal; null when none (no allocation).
     * Pair with {@link #revokedSince}. Rows, not ids, so each row's level survives its removal.
     */
    @Nullable
    public static LearnedAbility[] revocable(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref)
    {
        if (ref == null || !ref.isValid()) return null;

        AbilityStorageComponent storage = access.getComponent(ref, AbilityStorageComponent.getComponentType());
        if (storage == null) return null;

        LearnedAbility[] rows = storage.getRows();
        LearnedAbility[] snapshot = null;
        int count = 0;
        for (LearnedAbility row : rows)
        {
            if (!declaresRevoked(access, ref, row.key())) continue;
            if (snapshot == null) snapshot = new LearnedAbility[rows.length];
            snapshot[count++] = row;
        }
        return snapshot == null ? null : Arrays.copyOf(snapshot, count);
    }

    /**
     * Runs {@code OnRevoked} for every snapshot row no longer known. Call after the removal; checks
     * current state because the removal paths report results differently.
     */
    public static void revokedSince(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                    long tick, @Nullable LearnedAbility[] snapshot)
    {
        if (snapshot == null || snapshot.length == 0 || ref == null || !ref.isValid()) return;

        AbilityStorageComponent storage = access.getComponent(ref, AbilityStorageComponent.getComponentType());
        for (LearnedAbility row : snapshot)
        {
            if (storage != null && storage.knows(row.key())) continue;
            // OnRevoked runs after the row is gone, hence the snapshot's level; never for a waiting claim.
            runAcquisition(access, ref, tick, row.key(), row.level(), false);
        }
    }

    /** Asked of the holder's (possibly modded) copy: a mod-added OnRevoked still runs. */
    private static boolean declaresRevoked(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                           AbilityKey ability)
    {
        ProgramRegistry.Compiled compiled = AbilityPrograms.of(access, ref, ability);
        return compiled != null && compiled.leveling().hasOnRevoked();
    }

    /**
     * Shared body of learned and revokedSince. Looked up by id (a revoke has already removed the row) but
     * through the entity, so mod-added blocks are found.
     */
    private static void runAcquisition(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                       long tick, @Nullable AbilityKey ability, int level, boolean learning)
    {
        if (ref == null || !ref.isValid() || ability == null || ability.isNone()) return;

        ProgramRegistry.Compiled compiled = AbilityPrograms.of(access, ref, ability);
        if (compiled == null) return;

        Leveling leveling = compiled.leveling();
        ActionList block = learning ? leveling.onLearned() : leveling.onRevoked();
        if (block.isEmpty()) return;

        // Guards OnLearned cycles (A learns B learns A).
        guarded("acquisition", ability.name(), "granting", () ->
        {
            Program host = compiled.execute() != null ? compiled.execute() : Program.EMPTY;
            int tps = Math.max(1, access.getExternalData().getWorld().getTps());
            AbilityContext ctx = AbilitySystems.contextOn(access, ref, host, level, tick, tps);
            block.run(ctx);
            ctx.run();
        });
    }

    /**
     * Runs authored level blocks once per level crossed, in order, so an {@code "At": 5} entry fires
     * on a jump from 3 to 6 (and is undone on 6 to 3).
     */
    private static void runHooks(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick, int tps,
                                 LearnedAbility row, LevelHook[] entries, int first, int last, int step)
    {
        if (entries.length == 0) return;

        // Borrowed only for attribution; block values are compiled at binding depth and never index
        // the cast scratch.
        ProgramRegistry.Compiled compiled = AbilityPrograms.of(access, ref, row.key());
        Program host = compiled != null && compiled.execute() != null ? compiled.execute() : Program.EMPTY;

        for (int level = first; step > 0 ? level <= last : level >= last; level += step)
        {
            // Built at the level being crossed, not the level landed on.
            AbilityContext ctx = null;
            for (LevelHook hook : entries)
            {
                if (!hook.matches(level) || hook.isEmpty()) continue;

                if (ctx == null) ctx = AbilitySystems.contextOn(access, ref, host, level, tick, tps);
                hook.actions().run(ctx);
                ctx.run();
            }
        }
    }
}
