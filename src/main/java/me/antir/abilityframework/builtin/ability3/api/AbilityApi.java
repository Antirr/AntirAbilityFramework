package me.antir.abilityframework.builtin.ability3.api;

import me.antir.abilityframework.builtin.ability3.util.AbilityProgression;
import me.antir.abilityframework.builtin.ability3.world.BlockGuard;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.core.AbilityActivator;
import me.antir.abilityframework.builtin.ability3.core.action.combat.AddStatModifierAction;
import me.antir.abilityframework.builtin.ability3.core.action.state.CostAction;
import me.antir.abilityframework.builtin.ability3.core.dispatch.SlotSync;
import me.antir.abilityframework.builtin.ability3.core.query.EntityReach;
import me.antir.abilityframework.builtin.ability3.data.asset.AbilityAsset;
import me.antir.abilityframework.builtin.ability3.data.cost.IAbilityCost;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityCastRequestEvent;
import me.antir.abilityframework.builtin.ability3.core.AbilityHooks;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContextPool;
import me.antir.abilityframework.builtin.ability3.component.AbilityLoadout;
import me.antir.abilityframework.builtin.ability3.component.AbilityUnlocks;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.component.construct.TameData;
import me.antir.abilityframework.builtin.ability3.core.unlock.AbilityUnlockService;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityModifiers;
import me.antir.abilityframework.builtin.ability3.component.book.AbilitySlots;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Code-facing entry points for other plugins: define abilities in code, grant them,
 * and submit casts. Everything funnels through the same validation path as players
 * (design doc 7: one core, many doors).
 *
 * <pre>
 * AbilityApi.registerCodeAbility(AbilityAsset.code("npc_slam")
 *     .withMaxLevel(2)
 *     .withCooldown(ScaledFloat.of(4.0f), 1)
 *     .withExecute(new ForEachTargetAction(
 *         new SphereQuery(ScaledFloat.of(3.0f), false),
 *         new DealDamageAction(ScaledFloat.ofExpression("6 + 2 * level"), "Physical"),
 *         new KnockbackAction(ScaledFloat.of(0.5f), ScaledFloat.of(0.3f)))));
 * </pre>
 */
public final class AbilityApi
{
    /**
     * Abilities whose {@code OnUnlearn} hook is mid-run on this thread, keyed
     * {@code abilityId@entityIndex}. Worlds tick on their own threads, so a ThreadLocal is both
     * the correct scope and free of contention. See {@link #unlearn(Store, CommandBuffer, Ref, String)}.
     */
    private static final ThreadLocal<java.util.Set<String>> UNLEARNING = ThreadLocal.withInitial(java.util.HashSet::new);

    private AbilityApi() {}

    /**
     * The holder's compiled program for an ability — their modifier VARIANT when the ledger is
     * readable, else the base program. On the command-buffer learn path a brand-new ledger is still
     * a pending add and invisible to {@code getComponent}; the base program is the right answer
     * there anyway, since a ledger that did not exist a moment ago carries no modifiers.
     */
    private static AbilityProgram programOf(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer,
                                            Ref<EntityStore> entity, String abilityId)
    {
        return AbilityDefinitions.programFor(commandBuffer != null ? commandBuffer : store, entity, abilityId);
    }

    // ======================== BLOCK PROTECTION ========================
    /**
     * Installs a veto over ability-driven block edits — the seam a claim, region, or
     * spawn-protection plugin plugs into. Deny from ANY installed policy wins; there is no
     * force-allow, so one plugin cannot punch through another's claim.
     *
     * <p>Read {@link BlockProtectionPolicy} before implementing: this is called per candidate
     * block on a hot loop (a large domain writes thousands), so it must be fast and allocation-free.
     * Anything that needs the store or a region lookup belongs in
     * {@link BlockProtectionPolicy#forOperation}, which runs once per edit.
     *
     * <pre>
     * AbilityApi.addBlockProtectionPolicy((world, caster, actor, x, y, z, action) -&gt;
     *     !claims.isProtected(x, z) || claims.isMember(caster, x, z));
     * </pre>
     */
    public static void addBlockProtectionPolicy(BlockProtectionPolicy policy)
    {
        BlockGuard.addPolicy(policy);
    }

    /** Removes a previously installed policy (call on plugin unload). */
    public static void removeBlockProtectionPolicy(BlockProtectionPolicy policy)
    {
        BlockGuard.removePolicy(policy);
    }

    /**
     * Installs a veto over which ENTITIES an ability may act on — the counterpart to
     * {@link #addBlockProtectionPolicy}, covering every target query (and so ForEachTarget,
     * DealDamage, ApplyEffect …) plus the actions that scan the world directly: Pull, ApplyImpulse,
     * PinEntities. Deny from ANY installed policy wins.
     *
     * <pre>
     * AbilityApi.addEntityReachPolicy((world, caster, actor, target) -&gt;
     *     arena.sameRegion(actor, target));
     * </pre>
     */
    public static void addEntityReachPolicy(EntityReachPolicy policy)
    {
        EntityReach.addPolicy(policy);
    }

    /** Removes a previously installed reach policy (call on plugin unload). */
    public static void removeEntityReachPolicy(EntityReachPolicy policy)
    {
        EntityReach.removePolicy(policy);
    }

    /** Registers a code-defined ability; it joins the same table as JSON abilities. */
    public static void registerCodeAbility(AbilityAsset asset)
    {
        AbilityDefinitions.registerCodeAbility(asset);
    }

    /** The compiled program for an ability id, or null if unknown/failed to link. */
    public static AbilityProgram get(String abilityId) {
        return AbilityDefinitions.get(abilityId);
    }

    /**
     * Grants an ability (creating the slot table if needed). Routes through the unlock layer: the
     * ability always enters the book, but if its default-state {@code Unlock} requirements aren't
     * met it stays locked (not castable/slottable) until they are, then unlocks permanently.
     * @return false if already learned.
     */
    public static boolean learn(Store<EntityStore> store, Ref<EntityStore> entity, String abilityId, int level) {
        return learn(store, null, entity, abilityId, level);
    }

    /**
     * THE learn funnel — every other overload lands here, so the ability's {@code OnLearn} hook
     * runs on every path exactly once.
     *
     * <p>Anything running INSIDE a system must pass its buffer: hook actions write through one,
     * and without it the hook has to borrow a buffer from the store, which is only legal outside
     * a system. Same rule — and same reason — as
     * {@link AbilityProgression#grantExperience(Store, CommandBuffer, Ref, String, int)}.
     *
     * <p>With a buffer the prerequisite-chain resolve is skipped — not because the check needs a
     * store ({@link AbilityUnlockService#check} takes either), but because it would find nothing:
     * the book and unlock components this learn just queued through {@code PendingComponents} are
     * invisible to {@code CommandBuffer.getComponent} until the buffer flushes. Those unlocks land
     * on the next poll instead.
     *
     * @param commandBuffer the enclosing system's buffer, or {@code null} when not inside one
     */
    public static boolean learn(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer,
                                Ref<EntityStore> entity, String abilityId, int level)
    {
        int slot = AbilityUnlockService.seedOnLearn(store, commandBuffer, entity, abilityId, level);
        if (slot < 0) return false;
        // Learning may satisfy another gated ability's prerequisite — resolve the chain now.
        if (commandBuffer == null) AbilityUnlockService.check(store, entity);
        // OnLearn runs LAST: the slot exists and its gates are settled, so the hook sees a
        // finished book. It fires whether or not the ability ended up unlocked — the hook is on
        // entering the book, not on becoming castable (AbilityUnlockEvent is that one).
        AbilityProgram program = programOf(store, commandBuffer, entity, abilityId);
        if (program != null)
            AbilityHooks.run(store, commandBuffer, entity, program, program.onLearn, level, slot);
        return true;
    }

    /** Buffer-aware authored grant. @see #learn(Store, CommandBuffer, Ref, String, int) */
    public static boolean learn(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer,
                                Ref<EntityStore> entity, String abilityId, int level, boolean bypassUnlock)
    {
        boolean accepted = learn(store, commandBuffer, entity, abilityId, level);
        if (bypassUnlock) AbilityUnlockService.forceUnlock(store, commandBuffer, entity, abilityId);
        return accepted;
    }

    /**
     * Learn variant for AUTHORED grants — an NPC role kit, an operator command — where the
     * {@code Unlock} gate is player progression the grantee has no way to satisfy. With
     * {@code bypassUnlock} the ability is opened outright ({@link AbilityUnlockService#forceUnlock}),
     * including when it was ALREADY learned-but-locked, so the call doubles as "unlock what I
     * already granted".
     * @return false if it was already learned (it is still force-unlocked).
     */
    public static boolean learn(Store<EntityStore> store, Ref<EntityStore> entity, String abilityId, int level, boolean bypassUnlock)
    {
        boolean accepted = learn(store, entity, abilityId, level);
        if (bypassUnlock) AbilityUnlockService.forceUnlock(store, null, entity, abilityId);
        return accepted;
    }

    /** Opens an already-learned ability's gates outright. @see #learn(Store, Ref, String, int, boolean) */
    public static boolean forceUnlock(Store<EntityStore> store, Ref<EntityStore> entity, String abilityId) {
        return AbilityUnlockService.forceUnlock(store, null, entity, abilityId);
    }

    /** Removes an ability; loadout references (and any pending unlock requirements) are cleaned up. */
    public static boolean unlearn(Store<EntityStore> store, Ref<EntityStore> entity, String abilityId) {
        return unlearn(store, null, entity, abilityId);
    }

    /**
     * Same removal, running the ability's {@code OnUnlearn} hook through {@code commandBuffer}
     * when one is supplied. Anything running INSIDE a system must pass its buffer — see
     * {@link #learn(Store, CommandBuffer, Ref, String, int)} for why.
     *
     * @param commandBuffer the enclosing system's buffer, or {@code null} when not inside one
     */
    public static boolean unlearn(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer,
                                  Ref<EntityStore> entity, String abilityId)
    {
        AbilitySlots slots = AbilityBooks.slots(store, entity);
        int slot = slots != null ? slots.slotOf(abilityId) : -1;
        if (slot < 0) return false;

        // OnUnlearn runs BEFORE anything is torn down: the slot, its level and its state are all
        // still readable, which is the only moment they are. That ordering is also why it needs
        // the re-entrancy guard — the ability is still learned while its own hook runs, so a
        // hook that unlearns it again would recurse forever. Skipping only the HOOK (never the
        // removal below) keeps the nested call's return value honest.
        AbilityProgram program = AbilityDefinitions.programFor(store, entity, abilityId);
        if (program != null && !program.onUnlearn.isEmpty())
        {
            String inFlight = abilityId + '@' + entity.getIndex();
            if (UNLEARNING.get().add(inFlight))
            {
                try
                {
                    AbilityHooks.run(store, commandBuffer, entity, program, program.onUnlearn,
                            AbilityBooks.level(store, entity, abilityId), slot);
                }
                finally
                {
                    UNLEARNING.get().remove(inFlight);
                }
                // The hook may have unlearned it itself (or the entity may be gone); re-resolve
                // rather than removing a slot index that now means a different ability.
                slot = slots.slotOf(abilityId);
                if (slot < 0) return false;
            }
        }

        // Everything this ability published onto stats goes with it — found by its derived key, so
        // no author has to remember a teardown and none can be forgotten. A modifier left behind
        // would sit on the character for good, with no ability left to explain it.
        AddStatModifierAction.removeAllFrom(
                store.getComponent(entity, com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap.getComponentType()),
                abilityId);

        AbilityLoadout loadout =
            store.getComponent(entity, AbilitiesModule.abilityLoadoutType());
        if (loadout != null) {
            // Resolve legacy id-based slots first; afterwards they're book-slot ints
            // that the removal below must shift.
            loadout.migrateLegacy(store, entity);
        }
        AbilityBooks.unlearn(store, entity, abilityId);
        if (loadout != null) loadout.onBookSlotRemoved(slot);

        AbilityUnlocks unlocks = store.getComponent(entity, AbilityUnlocks.getComponentType());
        if (unlocks != null) unlocks.removeAbility(abilityId);

        // Unlearning a summonable forgets the caster's taming progress for it.
        TameData.forget(store.getComponent(entity, AbilityData.getComponentType()), abilityId);
        return true;
    }

    /** Whether the ability is currently unlocked and usable for the entity (learned and not locked). */
    public static boolean isUnlocked(Store<EntityStore> store, Ref<EntityStore> entity, String abilityId)
    {
        return AbilityUnlockService.isUnlocked(store, entity, abilityId);
    }

    /**
     * Grants ability experience through the event pipeline (AbilityExperienceEvent
     * scales/cancels, AbilityLevelUpEvent reports level gains).
     *
     * @return levels gained (0 = applied without levelling, or rejected).
     */
    public static int grantExperience(Store<EntityStore> store, Ref<EntityStore> entity,
                                      String abilityId, int amount) {
        return grantExperience(store, null, entity, abilityId, amount);
    }

    /**
     * Command-buffer variant, for granting from inside a system. Dispatch stays synchronous; the
     * buffer only decides who drains the resulting commands — without it a grant that re-enters
     * from an event handler fails with "Store is currently processing!".
     *
     * @param commandBuffer the enclosing system's buffer, or {@code null} when not inside one
     * @return levels gained (0 = applied without levelling, or rejected).
     */
    public static int grantExperience(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer,
                                      Ref<EntityStore> entity, String abilityId, int amount)
    {
        // Nothing learned at all — no slot table, so no ability to advance.
        if (AbilityBooks.slots(store, entity) == null) return 0;
        return AbilityProgression.grantExperience(
            store, commandBuffer, entity, abilityId, amount);
    }

    /**
     * Grants ability LEVELS outright, skipping the XP curve. Fires AbilityLevelUpEvent and runs the
     * ability's OnLevelUp blocks; no AbilityExperienceEvent, since no XP moved.
     *
     * @param commandBuffer the enclosing system's buffer, or {@code null} when not inside one
     * @return levels gained (0 = ability not known, or already capped).
     */
    public static int grantLevels(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer,
                                  Ref<EntityStore> entity, String abilityId, int levels)
    {
        // Nothing learned at all — no slot table, so no ability to advance.
        if (AbilityBooks.slots(store, entity) == null) return 0;
        return AbilityProgression.grantLevels(
            store, commandBuffer, entity, abilityId, levels);
    }

    /**
     * Raises an ability to {@code targetLevel}, never demoting one that is already higher.
     *
     * @param commandBuffer the enclosing system's buffer, or {@code null} when not inside one
     * @return levels gained (0 = no move).
     */
    public static int setAbilityLevel(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer,
                                      Ref<EntityStore> entity, String abilityId, int targetLevel)
    {
        // Nothing learned at all — no slot table, so no ability to advance.
        if (AbilityBooks.slots(store, entity) == null) return 0;
        return AbilityProgression.setLevel(
            store, commandBuffer, entity, abilityId, targetLevel);
    }

    /**
     * Command-buffer variant for use inside systems/interactions (deferred attach). Routes
     * through the unlock layer like {@link #learn(Store, Ref, String, int)}; prerequisite chains
     * resolve on the next unlock poll rather than immediately (no store on this path).
     */
    public static boolean learn(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, String abilityId, int level) {
        return learn(commandBuffer.getStore(), commandBuffer, entity, abilityId, level);
    }

    /**
     * Command-buffer variant of the authored grant. @see #learn(Store, Ref, String, int, boolean)
     */
    public static boolean learn(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, String abilityId, int level, boolean bypassUnlock) {
        return learn(commandBuffer.getStore(), commandBuffer, entity, abilityId, level, bypassUnlock);
    }

    /**
     * Flips the player's per-modifier on/off switch (default ON). Grants are untouched —
     * a disabled talent keeps its ref-counted sources and simply drops out of the compiled
     * variant until re-enabled. @return false if no ledger or already in that state.
     */
    public static boolean setModifierEnabled(Store<EntityStore> store, Ref<EntityStore> entity, String modifierId, boolean enabled)
    {
        AbilityModifiers ledger = AbilityBooks.modifiers(store, entity);
        return ledger != null && ledger.setModifierEnabled(modifierId, enabled);
    }

    /**
     * Supplies a caster's cast-speed factor (1.0 = baseline): ability recoveries — the
     * pause before the next combo stage / cast is accepted — are DIVIDED by it, so 1.5
     * chains 50% faster. A game mode registers one to source it from its own stats (e.g.
     * SwordTale's AttackSpeed attribute); without one everything runs at baseline.
     */
    @FunctionalInterface
    public interface CastSpeedProvider
    {
        float speedFactor(Store<EntityStore> store, Ref<EntityStore> caster);
    }

    private static volatile CastSpeedProvider castSpeedProvider;

    /** Installs the cast-speed provider (last registration wins; null clears). */
    public static void setCastSpeedProvider(CastSpeedProvider provider)
    {
        castSpeedProvider = provider;
    }

    /** The caster's cast-speed factor, clamped to a sane band (0.25x..10x); 1.0 without a provider. */
    public static float castSpeedFactor(Store<EntityStore> store, Ref<EntityStore> caster)
    {
        CastSpeedProvider provider = castSpeedProvider;
        if (provider == null) return 1.0f;
        float factor = provider.speedFactor(store, caster);
        if (!(factor > 0.25f)) return 0.25f; // also catches NaN
        return Math.min(factor, 10.0f);
    }

    /** Submits a cast request through the validation funnel (immediate dispatch). */
    public static void requestCast(Store<EntityStore> store, Ref<EntityStore> caster, String abilityId, AbilityCastRequestEvent.Origin origin)
    {
        store.invoke(caster, new AbilityCastRequestEvent(abilityId, origin));
    }

    /** Submits a cast request deferred to the command-buffer flush (use from systems). */
    public static void requestCast(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster, String abilityId, AbilityCastRequestEvent.Origin origin)
    {
        commandBuffer.invoke(caster, new AbilityCastRequestEvent(abilityId, origin));
    }

    /** Charged variant: chargeSeconds feeds Charge-phase scaling. */
    public static void requestCast(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster, String abilityId,
                                   AbilityCastRequestEvent.Origin origin, float chargeSeconds)
    {
        commandBuffer.invoke(caster, new AbilityCastRequestEvent(abilityId, origin, chargeSeconds));
    }

    /**
     * Forced charged variant: an item-bound cast that fires even if the caster hasn't
     * learned the ability — the learned/unlock gate is skipped (costs, conditions, and any
     * cooldown the ability would have when learned still apply). See
     * {@link AbilityActivator#activate}.
     */
    public static void requestCast(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster, String abilityId,
                                   AbilityCastRequestEvent.Origin origin, float chargeSeconds, boolean forced)
    {
        commandBuffer.invoke(caster, new AbilityCastRequestEvent(abilityId, origin, chargeSeconds, forced));
    }

    /**
     * Named-move variant: casts one authored MOVE of the ability (verbatim move name)
     * instead of the main timeline — the AI/script door to launch/grid/etc. variants.
     * Requires the ability to be learned (the move path has no forced door).
     */
    public static void requestCast(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster, String abilityId,
                                   String moveName, AbilityCastRequestEvent.Origin origin, float chargeSeconds)
    {
        commandBuffer.invoke(caster, new AbilityCastRequestEvent(abilityId, moveName, origin, chargeSeconds, false, -1));
    }

    /**
     * Slot-tagged variant: {@code pressOrdinal} (SlotRegistry) names the input slot the
     * press came from so combo next-hints chain per slot (moves-runners-dispatch 6.3).
     */
    public static void requestCast(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> caster, String abilityId,
                                   AbilityCastRequestEvent.Origin origin, float chargeSeconds, boolean forced, int pressOrdinal)
    {
        commandBuffer.invoke(caster, new AbilityCastRequestEvent(abilityId, origin, chargeSeconds, forced, pressOrdinal));
    }

    /**
     * Registers a per-slot sync listener (moves-runners-dispatch design 8): notified on
     * the world thread when an entity's slot MEANING changed (override written, combo
     * hint armed, variant bit flipped). Content plugins hook item/interaction swaps here
     * — see {@link SlotSync} for the protocol
     * reality of charge thresholds.
     */
    public static void addSlotSyncListener(SlotSync.Listener listener)
    {
        SlotSync.addListener(listener);
    }

    /** The charge window a slot ordinal resolves to right now (client bar/threshold surfaces). */
    public static SlotSync.ChargeProfile chargeProfile(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, int ordinal)
    {
        return SlotSync.chargeProfile(store, commandBuffer, entity, ordinal);
    }

    /** One cost entry of an ability as it would apply to an entity right now. */
    public record CostPreview(IAbilityCost cost, float amount, boolean affordable) {}

    /**
     * The effective costs of an ability for an entity, as a HUD would display them:
     * per cost entry, the post-modifier amount and whether the entity can currently
     * afford it. RENDER-ONLY and approximate by nature — the entries are harvested by
     * the compiler from the {@code IAbilityCost} actions in the program's leading check region
     * (costs are dynamic; a mid-payload spend at a different value is invisible here) —
     * and never consulted by execution or the AI. Empty when the ability is unknown or
     * not learned.
     *
     * <p>Must be called on the entity's world thread (it evaluates cost calculators
     * against live components through the command buffer).
     */
    public static java.util.List<CostPreview> previewCosts(Store<EntityStore> store, CommandBuffer<EntityStore> commands, Ref<EntityStore> entity, String abilityId)
    {
        int slot = AbilityBooks.slotOf(store, entity, abilityId);
        if (slot < 0) return java.util.List.of();
        AbilityProgram program = AbilityDefinitions.programFor(store, entity, abilityId);
        if (program == null || program.previewCosts.length == 0) return java.util.List.of();
        int level = AbilityBooks.level(store, entity, abilityId, program);
        AbilityContextPool pool =
            store.getResource(AbilityContextPool.getResourceType());
        AbilityContext ctx = pool.acquire();
        ctx.begin(store, commands, entity, program, level, 0L);
        ctx.slot = slot;
        try {
            java.util.List<CostPreview> previews = new java.util.ArrayList<>(program.previewCosts.length);
            for (CostAction action : program.previewCosts)
                for (IAbilityCost cost : action.costs())
                    previews.add(new CostPreview(cost, cost.effectiveAmount(ctx), cost.canAfford(ctx)));
            return previews;
        } finally {
            pool.release(ctx);
        }
    }
}
