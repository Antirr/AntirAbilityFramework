package me.antir.abilityframework.builtin.ability.data.unlock;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.api.events.AbilityUnlocked;
import me.antir.abilityframework.builtin.ability.api.events.CastEvents;
import me.antir.abilityframework.builtin.ability.components.AbilityUnlocksComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityStorageComponent;
import me.antir.abilityframework.builtin.ability.data.LearnedAbility;
import me.antir.abilityframework.builtin.ability.data.leveling.Progression;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.keys.DataObservers;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.components.PendingAttach;

import javax.annotation.Nullable;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The unlock runtime. Learning something gated records a claim instead of a row; a signal tests only
 * the gates that named it; a passing gate moves its claim into the library and opens whichever moves
 * are also satisfied. No per-tick work.
 *
 * <ul>
 * <li>{@link #claim}: from {@code AbilityApi.learn}, the only way a gated ability is acquired.</li>
 * <li>{@link #raise}: from whatever makes a requirement true.</li>
 * <li>{@link #settle}: on join, after reload and from the polled sweep; re-tests one entity's claims
 *     and gated moves regardless of signals.</li>
 * <li>{@link #grant}: bypasses the gate silently.</li>
 * </ul>
 */
public final class Unlocking
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    /**
     * The source an {@code "Auto"} gate records, so the ability is revocable by exactly what gave it
     * and a separate proper learn survives the gate being dropped.
     */
    public static final String AUTO_SOURCE = "unlock";

    /** How far a chain of unlocks may cascade in one raise; a cycle would loop the world thread. */
    private static final int MAX_CASCADE = 8;

    private Unlocking() {}

    // ======================== ACQUIRING ========================
    /**
     * Learns an ability, or records a claim on it when its gate is not met.
     *
     * @param source the claim to record, or null for the owner's own
     * @return the row, in the library if it opened, else in {@link AbilityUnlocksComponent}
     *         ({@link #isLocked} tells which)
     */
    public static LearnedAbility claim(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick,
                                       AbilityKey ability, int level, @Nullable String source)
    {
        if (ref == null || !ref.isValid()) return null;

        // Players and NPCs carry storage from spawn; an entity without it cannot hold abilities.
        AbilityStorageComponent storage = access.getComponent(ref, AbilityStorageComponent.getComponentType());
        if (storage == null) return null;

        UnlockGate gate = gateOf(ability);

        if (gate.isOpen())
        {
            LearnedAbility row = learnUnlocked(access, ref, tick, ability, level, source);
            cascade(access, ref, tick, ability);
            return row;
        }

        // A second claim on something already owned is an ordinary learn, never a demotion to a claim.
        if (storage.knows(ability))
        {
            LearnedAbility row = storage.learn(ability, level, source);
            cascade(access, ref, tick, ability);
            return row;
        }

        RequirementContext ctx = new RequirementContext().begin(access, ref, tick);
        if (gate.isMet(ctx))
        {
            LearnedAbility row = learnUnlocked(access, ref, tick, ability, level, source);
            fire(access, ref, new AbilityUnlocked(ability, Unlocks.ABILITY, row.level(), false));
            cascade(access, ref, tick, ability);
            return row;
        }

        // Claimed, not learned: nothing known changed, so nothing is raised.
        return PendingAttach.attach(access, ref, AbilityUnlocksComponent.getComponentType(), AbilityUnlocksComponent::new, tick)
            .claim(ability, level, source);
    }

    /** Puts an ability in the library and opens whichever of its moves are already earned. */
    private static LearnedAbility learnUnlocked(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                                long tick, AbilityKey ability, int level, @Nullable String source)
    {
        // Never null: claim, the only caller, refused an entity without storage.
        AbilityStorageComponent storage = access.getComponent(ref, AbilityStorageComponent.getComponentType());

        // Asked before the learn: afterwards a repeat claim is indistinguishable from an acquisition.
        boolean fresh = !storage.knows(ability);

        LearnedAbility row = storage.learn(ability, level, source);
        seedMoves(access, ref, tick, ability, row);

        // After the moves, so OnLearned sees every qualifying move already open.
        if (fresh) Progression.learned(access, ref, tick, row.key(), row.level());
        return row;
    }

    /**
     * Learns an ability with its gate waived and every move open (NPC kits, operator commands). Fires
     * no {@link AbilityUnlocked}: quest hooks and toasts must not read it as progress. OnLearned still
     * runs.
     */
    public static LearnedAbility grant(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick,
                                       AbilityKey ability, int level, @Nullable String source)
    {
        if (ref == null || !ref.isValid()) return null;

        // Before the take, so a claim is not lost on an entity that cannot hold abilities.
        AbilityStorageComponent storage = access.getComponent(ref, AbilityStorageComponent.getComponentType());
        if (storage == null) return null;

        AbilityUnlocksComponent unlocks = access.getComponent(ref, AbilityUnlocksComponent.getComponentType());
        LearnedAbility waiting = unlocks != null ? unlocks.take(ability) : null;

        boolean fresh = !storage.knows(ability);

        LearnedAbility row = waiting != null ? storage.adopt(waiting) : storage.learn(ability, level, source);
        if (waiting != null)
        {
            if (level > row.level()) row.setLevel(level);
            row.addSource(source);
        }
        row.unlockAllMoves();

        if (fresh) Progression.learned(access, ref, tick, row.key(), row.level());

        cascade(access, ref, tick, ability);
        return row;
    }

    /** Whether an ability is claimed for this entity but still waiting on its gate. */
    public static boolean isLocked(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                   @Nullable AbilityKey ability)
    {
        if (ref == null || !ref.isValid()) return false;

        AbilityUnlocksComponent unlocks = access.getComponent(ref, AbilityUnlocksComponent.getComponentType());
        return unlocks != null && unlocks.isWaiting(ability);
    }

    // ======================== SIGNALS ========================
    /**
     * Tells the layer that something changed about an entity. Near free when nothing watches the
     * signal, so raise without guarding at the call site.
     *
     * @param signalId from {@link Signals#intern}, cached by the raiser
     * @return whether anything opened
     */
    public static boolean raise(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                long tick, int signalId)
    {
        if (ref == null || !ref.isValid()) return false;

        Unlocks.Gated[] watchers = Unlocks.watching(signalId);
        if (watchers.length == 0) return false;
        return apply(access, ref, tick, watchers, new RequirementContext().begin(access, ref, tick), 0);
    }

    /** By name, for one-offs; repeat raisers should cache the id. */
    public static boolean raise(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                long tick, String signalName)
    {
        int id = Signals.indexOf(signalName);
        return id != me.antir.abilityframework.data.Names.UNKNOWN && raise(access, ref, tick, id);
    }

    /** Raises the {@code Ability:<id>} signal (learn, unlearn, level change). */
    public static boolean raiseAbility(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                       long tick, AbilityKey ability)
    {
        return raise(access, ref, tick, Signals.indexOf(Signals.ability(ability.name())));
    }

    private static boolean apply(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick,
                                 Unlocks.Gated[] watchers, RequirementContext ctx, int depth)
    {
        boolean any = false;
        for (Unlocks.Gated gated : watchers)
        {
            any |= gated.isAbility()
                ? openAbility(access, ref, tick, gated, ctx, depth)
                : openMove(access, ref, tick, gated, ctx);
        }
        return any;
    }

    /**
     * Tests one ability gate and, if it passes, moves its claim into the library. Skips abilities
     * already known and, unless the gate is {@code "Auto"}, unclaimed ones.
     */
    private static boolean openAbility(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick,
                                       Unlocks.Gated gated, RequirementContext ctx, int depth)
    {
        AbilityKey ability = gated.key();

        AbilityStorageComponent storage = access.getComponent(ref, AbilityStorageComponent.getComponentType());
        if (storage == null || storage.knows(ability)) return false;

        AbilityUnlocksComponent unlocks = access.getComponent(ref, AbilityUnlocksComponent.getComponentType());
        boolean claimed = unlocks != null && unlocks.isWaiting(ability);
        if (!claimed && !gated.gate().isAuto()) return false;

        if (!gated.gate().isMet(ctx)) return false;

        LearnedAbility row = claimed ? unlocks.take(ability) : new LearnedAbility(ability, LearnedAbility.DEFAULT_LEVEL);
        if (!claimed) row.addSource(AUTO_SOURCE);

        row = storage.adopt(row);
        seedMoves(access, ref, tick, ability, row);

        // Always fresh: known abilities were refused above.
        Progression.learned(access, ref, tick, row.key(), row.level());

        fire(access, ref, new AbilityUnlocked(ability, Unlocks.ABILITY, row.level(), !claimed));
        cascadeTo(access, ref, tick, gated.selfSignal(), depth);
        return true;
    }

    /** Tests one move gate against an ability the entity already has. */
    private static boolean openMove(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick,
                                    Unlocks.Gated gated, RequirementContext ctx)
    {
        AbilityStorageComponent storage = access.getComponent(ref, AbilityStorageComponent.getComponentType());
        if (storage == null) return false;

        LearnedAbility row = storage.getRow(gated.key());
        if (row == null || row.isMoveUnlocked(gated.moveIndex())) return false;
        if (!gated.gate().isMet(ctx)) return false;

        row.unlockMove(gated.moveIndex());
        fire(access, ref, new AbilityUnlocked(gated.key(), gated.moveIndex(), row.level(), false));
        return true;
    }

    /** Opens whichever of an ability's gated moves are already earned. */
    private static void seedMoves(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick,
                                  AbilityKey ability, LearnedAbility row)
    {
        UnlockGates gates = gatesOf(ability);
        long pending = gates.gatedMask() & ~row.unlockedMoves();
        if (pending == 0L) return;

        RequirementContext ctx = new RequirementContext().begin(access, ref, tick);
        while (pending != 0L)
        {
            int move = Long.numberOfTrailingZeros(pending);
            pending &= pending - 1;

            if (!gates.move(move).isMet(ctx)) continue;
            if (row.unlockMove(move))
                fire(access, ref, new AbilityUnlocked(ability, move, row.level(), false));
        }
    }

    /**
     * Closes gated moves whose gate no longer holds (after a demotion); the inverse of
     * {@link #seedMoves}. Re-tests every open gated move, so a move opened by hand via
     * {@code AbilityApi.unlockMove} also closes if its gate fails. Fires no event.
     *
     * @return how many moves closed
     */
    public static int resealMoves(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                  long tick, @Nullable AbilityKey ability)
    {
        if (ref == null || !ref.isValid()) return 0;

        AbilityStorageComponent storage = access.getComponent(ref, AbilityStorageComponent.getComponentType());
        LearnedAbility row = storage != null ? storage.getRow(ability) : null;
        if (row == null) return 0;

        UnlockGates gates = gatesOf(row.key());
        long open = gates.gatedMask() & row.unlockedMoves();
        if (open == 0L) return 0;

        RequirementContext ctx = new RequirementContext().begin(access, ref, tick);
        long closing = 0L;
        long pending = open;
        while (pending != 0L)
        {
            int move = Long.numberOfTrailingZeros(pending);
            pending &= pending - 1;

            if (!gates.move(move).isMet(ctx)) closing |= 1L << move;
        }
        if (closing == 0L) return 0;

        row.setUnlockedMoves(row.unlockedMoves() & ~closing);
        return Long.bitCount(closing);
    }

    private static void cascade(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick,
                                AbilityKey ability)
    {
        cascadeTo(access, ref, tick, Signals.indexOf(Signals.ability(ability.name())), 0);
    }

    /** Wakes whatever was chained on an ability that just opened. */
    private static void cascadeTo(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick,
                                  int signalId, int depth)
    {
        Unlocks.Gated[] chained = Unlocks.watching(signalId);
        if (chained.length == 0) return;

        if (depth >= MAX_CASCADE)
        {
            LOGGER.atWarning().log("unlock cascade stopped at depth %d on signal '%s'; the content"
                + " has a requirement cycle", MAX_CASCADE, Signals.name(signalId));
            return;
        }
        apply(access, ref, tick, chained, new RequirementContext().begin(access, ref, tick), depth + 1);
    }

    // ======================== SETTLING ========================
    /**
     * Re-tests everything one entity is waiting on, ignoring signals: catches claims satisfied while
     * offline, gates added by a reload, and requirements with no signal (polled sweep). Cost is
     * bounded by the entity's own claims and gated moves.
     *
     * @return whether anything opened
     */
    public static boolean settle(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, long tick)
    {
        if (ref == null || !ref.isValid()) return false;

        RequirementContext ctx = new RequirementContext().begin(access, ref, tick);
        boolean any = false;
        for (int pass = 0; pass < MAX_CASCADE; pass++)
        {
            if (!settlePass(access, ref, tick, ctx)) return any;
            any = true;
        }
        return any;
    }

    /** One sweep of the entity's claims (snapshotted: promotion replaces the array) and gated moves. */
    private static boolean settlePass(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, long tick,
                                      RequirementContext ctx)
    {
        AbilityStorageComponent storage = access.getComponent(ref, AbilityStorageComponent.getComponentType());
        if (storage == null) return false;

        boolean any = false;

        AbilityUnlocksComponent unlocks = access.getComponent(ref, AbilityUnlocksComponent.getComponentType());
        if (unlocks != null && !unlocks.isEmpty())
        {
            LearnedAbility[] waiting = unlocks.rows().clone();
            for (LearnedAbility claim : waiting)
            {
                AbilityKey ability = claim.key();
                UnlockGate gate = gateOf(ability);

                // A gate the content dropped releases its claim outright.
                if (!gate.isOpen() && !gate.isMet(ctx)) continue;

                LearnedAbility row = unlocks.take(ability);
                if (row == null) continue;

                row = storage.adopt(row);
                seedMoves(access, ref, tick, ability, row);
                fire(access, ref, new AbilityUnlocked(ability, Unlocks.ABILITY, row.level(), false));
                any = true;
            }
        }

        for (LearnedAbility row : storage.getRows())
        {
            UnlockGates gates = gatesOf(row.key());
            if ((gates.gatedMask() & ~row.unlockedMoves()) == 0L) continue;

            long before = row.unlockedMoves();
            seedMoves(access, ref, tick, row.key(), row);
            if (row.unlockedMoves() != before) any = true;
        }
        return any;
    }

    // ======================== DATA OBSERVERS ========================
    /**
     * Wires a {@code DataObservers} listener for every data key some gate reads. Called after every
     * compile. Writes from outside a cast must raise {@link Signals#data} themselves.
     */
    public static void installDataObservers()
    {
        for (int id = 0; id < AbilityVocabulary.keyCount(); id++)
        {
            DataKey key = AbilityVocabulary.key(id);
            if (key == null) continue;

            int signal = Signals.indexOf(Signals.data(key.name()));
            if (signal == me.antir.abilityframework.data.Names.UNKNOWN || !Unlocks.isWatched(signal)) continue;
            if (!OBSERVED.add(id)) continue;

            DataObservers.register(key, (context, changed, before, after) ->
            {
                if (before == after) return;
                raise(context.getStore(), context.getCasterRef(), context.tick(), signal);
            });
        }
    }

    /**
     * Keys that already have their listener. {@code DataObservers} has no remove, so re-registering
     * per reload would stack listeners; an old listener stays correct since it reads the current
     * watcher table. Grows only.
     */
    private static final Set<Integer> OBSERVED = ConcurrentHashMap.newKeySet();

    // ======================== LOOKUP ========================
    /**
     * An ability's gates, or {@link UnlockGates#NONE}. Always the file's: mods may not introduce an
     * {@code Unlock}, so there are no per-entity gates.
     */
    public static UnlockGates gatesOf(@Nullable AbilityKey ability)
    {
        ProgramRegistry.Compiled compiled = ProgramRegistry.of(ability);
        return compiled != null ? compiled.gates() : UnlockGates.NONE;
    }

    public static UnlockGates gatesOf(@Nullable String abilityId) {
        return gatesOf(AbilityKey.find(abilityId));
    }

    /** An ability's own gate, or {@link UnlockGate#OPEN}. */
    public static UnlockGate gateOf(@Nullable AbilityKey ability) {
        return gatesOf(ability).ability();
    }

    public static UnlockGate gateOf(@Nullable String abilityId) {
        return gateOf(AbilityKey.find(abilityId));
    }

    private static void fire(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, AbilityUnlocked event) {
        CastEvents.fire(access, ref, event);
    }
}
