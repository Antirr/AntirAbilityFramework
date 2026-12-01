package me.antir.abilityframework.builtin.ability3.systems;

import com.hypixel.hytale.component.*;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.component.system.RefSystem;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.component.runtime.CastState;
import me.antir.abilityframework.builtin.ability3.component.runtime.PendingChannelRestore;
import me.antir.abilityframework.builtin.ability3.component.runtime.Runners;
import me.antir.abilityframework.builtin.ability3.component.runtime.Suspension;
import me.antir.abilityframework.builtin.ability3.core.action.control.ChannelAction;
import me.antir.abilityframework.builtin.ability3.core.cast.Cast;
import me.antir.abilityframework.builtin.ability3.core.cast.CastOps;
import me.antir.abilityframework.builtin.ability3.core.cast.CastRuntime;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.runner.Runner;
import me.antir.abilityframework.builtin.ability3.core.runner.RunnerOps;
import me.antir.abilityframework.builtin.ability3.api.events.runner.CastStopEvent;
import me.antir.abilityframework.builtin.ability3.api.events.runner.RunnerStopEvent;

import javax.annotation.Nonnull;

public class RunnerSystems
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    @Nonnull
    private static final ComponentType<EntityStore, Runners> RUNNERS_COMPONENT_TYPE = Runners.getComponentType();

    @Nonnull
    private static final ComponentType<EntityStore, CastState> CAST_STATE_COMPONENT_TYPE = CastState.getComponentType();

    /**
     * Wakes live runners (moves-runners-dispatch design 4.5): channel pulses and timed ends.
     * Archetype-scoped to {@link Runners}, so only entities with something suspended are
     * ever touched — two long compares per live runner per tick. Runners started THIS tick
     * sit on pending components and are first visited next tick (their wakes are always
     * at least one tick out).
     */
    public static final class TickSystem extends EntityTickingSystem<EntityStore>
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(RUNNERS_COMPONENT_TYPE);
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Runners comp = archetypeChunk.getComponent(entityIdx, RUNNERS_COMPONENT_TYPE);
            if (comp == null) return;

            Ref<EntityStore> owner = archetypeChunk.getReferenceTo(entityIdx);
            if (comp.isEmpty())
            {
                // Backstop sweeper: an attach-then-drain left an empty component behind.
                RunnerOps.maybeQueueRemoval(commandBuffer, owner, comp);
                return;
            }

            // The framework's pause finally reaches the runners. Suspend(Timeline) is what
            // freezes a cast, and until this test existed it froze constructs and projectiles
            // while a stunned caster's channel kept pulsing — still billing upkeep, still
            // pushing people around. Frozen time is BANKED, not burned: the schedule shifts
            // with the clock, so a 3s channel paused for 10s still has its 3s left.
            if (Suspension.isSuspended(commandBuffer, owner, Suspension.TIMELINE))
            {
                for (int i = 0; i < comp.count(); i++) hold(comp.at(i));
                return;
            }

            long tick = store.getExternalData().getWorld().getTick();
            // Downward: a completing runner swap-removes itself; continuations appended
            // during a wake land at the end and are first processed next tick.
            for (int i = comp.count() - 1; i >= 0; i--)
            {
                if (i >= comp.count()) continue; // a wake ended several runners at once
                Runner runner = comp.at(i);
                if (runner.isEnding()) continue;
                if (runner.endTick <= tick)
                {
                    byte reason = (runner.flags & Runner.FLAG_ABANDON) != 0 ? RunnerOps.END_ABANDON : RunnerOps.END_COMPLETE;
                    RunnerOps.end(store, commandBuffer, owner, comp, runner, reason);
                    continue;
                }
                if (runner.nextPulseTick <= tick)
                {
                    runner.nextPulseTick += Math.max(1, runner.pulseTicks);
                    runner.driver.pulse(store, commandBuffer, owner, runner);
                }
            }
        }

        /**
         * Slides one runner's schedule forward a tick so a suspended entity banks the frozen
         * time instead of spending it. {@link Long#MAX_VALUE} is the "never" sentinel on both
         * fields — an endless channel and a non-pulsing runner — and must stay put rather than
         * overflow into the past.
         */
        private static void hold(Runner runner)
        {
            if (runner.endTick != Long.MAX_VALUE) runner.endTick++;
            if (runner.nextPulseTick != Long.MAX_VALUE) runner.nextPulseTick++;
        }
    }

    /**
     * Entity-despawn sweep (moves-runners-dispatch design 7): a dying entity's runners are
     * interrupted so their cross-entity cascades still fire — the grabber logging out
     * releases the victim's Held state (the construct parentLostPolicy hole, plugged the
     * same way). Archetype-scoped to {@link Runners}; idle despawns cost nothing.
     */
    public static final class SweepSystem extends RefSystem<EntityStore>
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(RUNNERS_COMPONENT_TYPE);
        }

        @Override
        public void onEntityAdded(@Nonnull Ref<EntityStore> ref, @Nonnull AddReason reason,
                                  @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {}

        @Override
        public void onEntityRemove(@Nonnull Ref<EntityStore> ref, @Nonnull RemoveReason reason,
                                   @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Runners comp = store.getComponent(ref, RUNNERS_COMPONENT_TYPE);
            if (comp == null || comp.isEmpty()) return;
            // No persistence branch here, and none is reachable: what is left in Runners is
            // foreign installs and holders, and a Persistent channel On: Target is a link error
            // (a foreign entry has no stance of its own to restore). Everything here unwinds.
            RunnerOps.endAll(store, commandBuffer, ref, comp, RunnerOps.END_INTERRUPT);
        }
    }

    /**
     * Puts back the stances that were up when the owner last unloaded (the load-side half of a
     * {@code Channel}'s {@code Persistent} flag). Queried on {@link PendingChannelRestore},
     * which {@code AbilitiesModule.onPlayerJoin} attaches ONLY to a player who rejoined holding
     * something — so this runs once, for that entity, on the tick after they join, and the
     * query is empty for everyone else. The join hook is where the decision belongs; the tick
     * is only borrowed for its {@link CommandBuffer}, which installing a runner needs and which
     * {@code onPlayerJoin} has no way to obtain.
     *
     * <p>A record whose ability is no longer learned, or whose channel has moved off its saved
     * lane, is dropped rather than guessed at: the ability's shape changed underneath the save,
     * and re-installing the wrong channel is worse than not installing one.
     */
    public static final class RestoreSystem extends EntityTickingSystem<EntityStore>
    {
        @Nonnull
        private static final ComponentType<EntityStore, PendingChannelRestore> PENDING_COMPONENT_TYPE =
            PendingChannelRestore.getComponentType();

        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(PENDING_COMPONENT_TYPE);
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Ref<EntityStore> owner = archetypeChunk.getReferenceTo(entityIdx);
            // Dropped first and unconditionally: every path below is one-shot, and a tag left
            // behind by an early return would re-run the whole pass next tick.
            commandBuffer.tryRemoveComponent(owner, PENDING_COMPONENT_TYPE);

            // An entity that knows nothing has nothing to restore INTO — the same gate the book's
            // presence used to be.
            if (AbilityBooks.slots(store, owner) == null) return;
            CastState casts = archetypeChunk.getComponent(entityIdx, CAST_STATE_COMPONENT_TYPE);
            if (casts == null || casts.restoreCount() == 0) return;
            // Drained in one pass and dropped: every record either becomes a live cast (which IS
            // the new record) or was unrestorable, and either way it must not be re-read.
            for (int i = 0; i < casts.restoreCount(); i++)
            {
                String abilityId = casts.restoreAbility(i);
                AbilityProgram program = AbilityDefinitions.programFor(store, owner, abilityId);
                ChannelAction channel = program != null
                    ? ChannelAction.find(program, casts.restoreLane(i), casts.restoreOrdinal(i)) : null;
                if (channel == null || !channel.isPersistent())
                {
                    LOGGER.atInfo().log("dropping unrestorable channel record: %s lane=%s (%s)", abilityId, casts.restoreLane(i),
                        program == null ? "ability no longer learned" : "no persistent channel on that lane");
                    continue;
                }
                channel.restore(store, commandBuffer, owner, program,
                    casts.restoreLevel(i), casts.restoreSlot(i), casts.restoreRemainingTicks(i));
            }
            casts.clearRestores();
            CastOps.maybeQueueRemoval(commandBuffer, owner, casts);
        }
    }

    /**
     * Interrupts: damage taken stops every INTERRUPTIBLE runner (a windup or channel that
     * declared itself breakable — recoveries never are). The Runners query means this only
     * ever fires for entities with something suspended. Cleanup still runs (a channel's
     * OnEnd); the payload is skipped — the old cast-interrupt contract, runner-shaped.
     */
    public static final class InterruptSystem extends DamageEventSystem
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(RUNNERS_COMPONENT_TYPE);
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
        {
            if (damage.isCancelled() || damage.getAmount() <= 0.0f) return;

            Runners comp = archetypeChunk.getComponent(entityIdx, RUNNERS_COMPONENT_TYPE);
            if (comp == null || comp.isEmpty()) return;
            Ref<EntityStore> owner = archetypeChunk.getReferenceTo(entityIdx);
            for (int i = comp.count() - 1; i >= 0; i--)
            {
                if (i >= comp.count()) continue;
                Runner runner = comp.at(i);
                if (runner.isEnding() || !runner.isInterruptible()) continue;
                RunnerOps.end(store, commandBuffer, owner, comp, runner, RunnerOps.END_INTERRUPT);
            }
        }
    }

    // ======================== CAST TWINS ========================
    // Three of the five lifecycle triggers now exist twice — once per live container — because
    // the engine gives a tick, a damage event and a ref removal three different base classes and
    // an archetype query is an AND. The BODIES are the same rules; only the component differs.

    /**
     * {@link TickSystem} for casts: segment deadlines and channel pulses, plus the same banked
     * time slide under {@code Suspension.TIMELINE} — frozen time is banked, not burned, so a 3s
     * channel paused for 10s still has its 3s left.
     */
    public static final class CastTickSystem extends EntityTickingSystem<EntityStore>
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(CAST_STATE_COMPONENT_TYPE);
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            CastState comp = archetypeChunk.getComponent(entityIdx, CAST_STATE_COMPONENT_TYPE);
            if (comp == null) return;

            Ref<EntityStore> owner = archetypeChunk.getReferenceTo(entityIdx);
            if (comp.isEmpty())
            {
                CastOps.maybeQueueRemoval(commandBuffer, owner, comp);
                return;
            }

            if (Suspension.isSuspended(commandBuffer, owner, Suspension.TIMELINE))
            {
                for (int i = 0; i < comp.count(); i++) hold(comp.at(i));
                return;
            }

            long tick = store.getExternalData().getWorld().getTick();
            for (int i = comp.count() - 1; i >= 0; i--)
            {
                if (i >= comp.count()) continue;
                Cast cast = comp.at(i);
                if (cast.isEnding()) continue;
                if (cast.endTick <= tick)
                {
                    byte reason = (cast.flags & Cast.FLAG_ABANDON) != 0 ? RunnerOps.END_ABANDON : RunnerOps.END_COMPLETE;
                    CastOps.end(store, commandBuffer, owner, comp, cast, reason);
                    continue;
                }
                if (cast.nextPulseTick <= tick)
                {
                    cast.nextPulseTick += Math.max(1, cast.pulseTicks);
                    CastRuntime.pulse(store, commandBuffer, owner, cast);
                }
            }
        }

        private static void hold(Cast cast)
        {
            if (cast.endTick != Long.MAX_VALUE) cast.endTick++;
            if (cast.nextPulseTick != Long.MAX_VALUE) cast.nextPulseTick++;
        }
    }

    /** {@link SweepSystem} for casts: a dying entity's casts are interrupted so cascades still fire. */
    public static final class CastSweepSystem extends RefSystem<EntityStore>
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(CAST_STATE_COMPONENT_TYPE);
        }

        @Override
        public void onEntityAdded(@Nonnull Ref<EntityStore> ref, @Nonnull AddReason reason,
                                  @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {}

        @Override
        public void onEntityRemove(@Nonnull Ref<EntityStore> ref, @Nonnull RemoveReason reason,
                                   @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            CastState comp = store.getComponent(ref, CAST_STATE_COMPONENT_TYPE);
            if (comp == null || comp.isEmpty()) return;
            // UNLOAD is a logout or a world change — the entity is coming back. A PERSISTENT cast
            // is left standing, untouched: no callbacks, so OnEnd does not run and nothing the
            // stance set up is undone, AND the entry survives into the component that is about to
            // be written to disk. That is the whole reason the rebuild can skip OnStart — the
            // durable state (the AbilityData flag, the engine's EffectController entry) was never
            // taken away. Everything else, and every genuine REMOVE, unwinds and forgets.
            boolean unload = reason == RemoveReason.UNLOAD;
            if (unload) comp.stampRemaining(store.getExternalData().getWorld().getTick());
            for (int i = comp.count() - 1; i >= 0; i--)
            {
                if (i >= comp.count()) continue;
                Cast cast = comp.at(i);
                if (unload && cast.persistent) continue;
                CastOps.end(store, commandBuffer, ref, comp, cast, RunnerOps.END_INTERRUPT);
            }
        }
    }

    /** {@link InterruptSystem} for casts: damage stops every INTERRUPTIBLE segment. */
    public static final class CastInterruptSystem extends DamageEventSystem
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(CAST_STATE_COMPONENT_TYPE);
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
        {
            if (damage.isCancelled() || damage.getAmount() <= 0.0f) return;

            CastState comp = archetypeChunk.getComponent(entityIdx, CAST_STATE_COMPONENT_TYPE);
            if (comp == null || comp.isEmpty()) return;
            Ref<EntityStore> owner = archetypeChunk.getReferenceTo(entityIdx);
            for (int i = comp.count() - 1; i >= 0; i--)
            {
                if (i >= comp.count()) continue;
                Cast cast = comp.at(i);
                if (cast.isEnding() || !cast.isInterruptible()) continue;
                CastOps.end(store, commandBuffer, owner, comp, cast, RunnerOps.END_INTERRUPT);
            }
        }
    }

    /**
     * Applies cross-entity runner cascades (moves-runners-dispatch design 7): a grip ending on
     * the grabber enqueued a {@link RunnerStopEvent} for the victim's Held runner; this system
     * ends it at the sync point. Stale ids fizzle inside endById.
     *
     * <p>Deliberately NOT twinned: a dependent is only ever registered for an {@code On: Target}
     * install, which is foreign by definition, so a cascade always lands in {@link Runners}. A
     * cast can be the parent of one; it can never be the child.
     */
    public static final class StopSystem extends EntityEventSystem<EntityStore, RunnerStopEvent>
    {
        public StopSystem()
        {
            super(RunnerStopEvent.class);
        }

        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(RUNNERS_COMPONENT_TYPE);
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull RunnerStopEvent event)
        {
            Ref<EntityStore> owner = archetypeChunk.getReferenceTo(entityIdx);
            RunnerOps.endById(store, commandBuffer, owner, event.runnerId(), event.reason());
        }
    }

    /**
     * Ends one cast by id at the sync point — for callers holding an id but no
     * {@link CommandBuffer} (the clash resolver interrupting a lost swing, the debug command).
     */
    public static final class CastStopSystem extends EntityEventSystem<EntityStore, CastStopEvent>
    {
        public CastStopSystem()
        {
            super(CastStopEvent.class);
        }

        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(CAST_STATE_COMPONENT_TYPE);
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull CastStopEvent event)
        {
            Ref<EntityStore> owner = archetypeChunk.getReferenceTo(entityIdx);
            CastOps.endById(store, commandBuffer, owner, event.castEntryId(), event.reason());
        }
    }
}
