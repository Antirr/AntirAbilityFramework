package me.antir.abilityframework.builtin.ability3.systems;

import com.hypixel.hytale.component.*;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EcsEvent;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.component.system.WorldEventSystem;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.component.system.tick.TickingSystem;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.component.book.AbilitySlots;
import me.antir.abilityframework.builtin.ability3.component.AbilityLoadout;
import me.antir.abilityframework.builtin.ability3.component.AbilityUnlocks;
import me.antir.abilityframework.builtin.ability3.core.AbilityActivator;
import me.antir.abilityframework.builtin.ability3.core.TriggerDispatch;
import me.antir.abilityframework.builtin.ability3.core.dispatch.SlotRegistry;
import me.antir.abilityframework.builtin.ability3.core.dispatch.Variants;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.triggers.OnTickIntervalTrigger;
import me.antir.abilityframework.builtin.ability3.core.triggers.Trigger;
import me.antir.abilityframework.builtin.ability3.core.triggers.TriggerFamily;
import me.antir.abilityframework.builtin.ability3.core.unlock.AbilityUnlockService;
import me.antir.abilityframework.builtin.ability3.data.CastResult;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityLevelUpEvent;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityCastRequestEvent;
import me.antir.abilityframework.builtin.ability3.api.events.AbilitySlotTapEvent;
import me.antir.abilityframework.builtin.ability3.api.events.AbilityHoldEvent;
import me.antir.abilityframework.builtin.ability3.core.slots.SlotActivateInteraction;
import me.antir.abilityframework.builtin.ability3.component.resource.AbilityScheduler;

import javax.annotation.Nonnull;

public class AbilitySystems
{
    @Nonnull
    private static final ComponentType<EntityStore, AbilitySlots> ABILITY_SLOTS_COMPONENT_TYPE = AbilitySlots.getComponentType();

    /**
     * The manual door (design doc 7): cast requests from players, AI, and scripts feed the
     * shared activation funnel; this system only reports failures back to player casters.
     */
    public static final class RequestSystem extends EntityEventSystem<EntityStore, AbilityCastRequestEvent>
    {
        public RequestSystem()
        {
            super(AbilityCastRequestEvent.class);
        }

        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(ABILITY_SLOTS_COMPONENT_TYPE);
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull AbilityCastRequestEvent event)
        {
            Ref<EntityStore> caster = archetypeChunk.getReferenceTo(entityIdx);
            AbilitySlots slots = archetypeChunk.getComponent(entityIdx, ABILITY_SLOTS_COMPONENT_TYPE);
            if (slots == null) return;

            // A state-radial SELECTION is not a cast: it is a TRANSITION, so it runs the picked
            // state's OnEnter and stops, before any door/cooldown reasoning below.
            //
            // OnEnter rather than the state's Execute, which is what this used to run. Execute is
            // the state's answer to being CAST — for a stance, "turn on in this mode, and pay for
            // it" — and firing that from a menu made picking a mode indistinguishable from
            // activating it. OnEnter is the state's answer to being ENTERED, which is exactly what
            // a slice does, and it is the hook a ChangeState already runs, so a mode reached from
            // the wheel and one reached from an action now behave the same.
            //
            // The wheel has already written the state (it holds no command buffer, so it cannot
            // run hooks itself) — changeState therefore sees current == target, skips the OnExit
            // of the state actually left, and runs OnEnter. That lost OnExit is the one gap in
            // menu-driven transitions; a state whose teardown must survive being switched away
            // from by wheel needs it in its successor's OnEnter, not its own OnExit.
            if (event.origin() == AbilityCastRequestEvent.Origin.STATE_SELECT)
            {
                AbilityProgram selected = AbilityDefinitions.programFor(store, caster, event.abilityId());
                int slot = AbilityBooks.slotOf(store, caster, event.abilityId());
                if (selected != null && slot >= 0)
                    AbilityActivator.changeState(store, commandBuffer, caster, selected, slot,
                        AbilityBooks.state(store, caster, event.abilityId(), selected.defaultStateName));
                return;
            }

            AbilityActivator.Door door = event.origin() == AbilityCastRequestEvent.Origin.WORLD
                ? AbilityActivator.Door.WORLD : AbilityActivator.Door.MANUAL;
            CastResult result;
            if (event.moveName().isEmpty())
            {
                result = AbilityActivator.activate(store, commandBuffer, caster, event.abilityId(),
                        door, event.chargeSeconds(), null, event.forced(), event.pressOrdinal());
            }
            else
            {
                // Named-move door (AI/scripts): cast one authored move through the same gates.
                // Resolved against the slot's STATE, so a name two stances both own — "Default"
                // above all — picks the one the slot is actually in rather than whichever sorted
                // first. An unlearned ability has no slot and so no state: the shared one.
                AbilityProgram program = AbilityDefinitions.programFor(store, caster, event.abilityId());
                AbilityProgram.Move move = program == null ? null
                    : program.move(event.moveName(),
                        AbilityBooks.stateBit(store, caster, event.abilityId(), program));
                result = move == null ? CastResult.UNKNOWN_ABILITY
                    : AbilityActivator.castMove(store, commandBuffer, caster, event.abilityId(), move.index,
                        null, event.pressOrdinal(), event.chargeSeconds() > 0.0f ? event.chargeSeconds() : -1.0f, door);
            }

            // QUEUED is buffered input feel, not a failure — never worth a chat line.
            if (result != CastResult.OK && result != CastResult.QUEUED && event.origin() == AbilityCastRequestEvent.Origin.PLAYER)
            {
                PlayerRef player = store.getComponent(caster, PlayerRef.getComponentType());
                if (player != null) player.sendMessage(Message.raw("Cannot cast " + event.abilityId() + ": " + result));
            }
        }
    }

    /**
     * The slot-tap door: replays a slot button press for a caller that has no button — the ability
     * wheel. Everything the tap means is decided by {@link SlotActivateInteraction#tap}, the same
     * code the real button runs, so a tile and its key can never drift apart.
     */
    public static final class SlotTapSystem extends EntityEventSystem<EntityStore, AbilitySlotTapEvent>
    {
        public SlotTapSystem()
        {
            super(AbilitySlotTapEvent.class);
        }

        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(ABILITY_SLOTS_COMPONENT_TYPE);
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull AbilitySlotTapEvent event)
        {
            Ref<EntityStore> caster = archetypeChunk.getReferenceTo(entityIdx);
            AbilityLoadout loadout = commandBuffer.getComponent(caster, AbilityLoadout.getComponentType());
            if (loadout == null) return;

            String abilityId = loadout.abilityIdAtSlot(commandBuffer, caster, event.loadoutSlot());
            if (abilityId.isEmpty()) return;
            AbilityProgram program = AbilityDefinitions.programFor(commandBuffer, caster, abilityId);
            if (program == null) return;

            // 0 seconds held: a click is a tap, never a charge. An ability whose entry branches on
            // ChargeLevel (Reinforcement's Focus) therefore takes its tap path and toggles, exactly
            // as a quick key press does — the hold path belongs to the key, which can be held.
            SlotActivateInteraction.tap(store, commandBuffer, caster, loadout, program, abilityId,
                event.loadoutSlot(), 0.0f);
        }
    }

    /**
     * The held door: press ACTIVATES through the shared funnel (cooldown, costs, conditions,
     * phases — a Duration-0 Channel becomes until-released), release completes the channel
     * so the Execute payload and Recovery still run. "Active while held, deactivates when
     * let go" is therefore just a channel whose end is the release.
     */
    public static final class HoldSystem extends EntityEventSystem<EntityStore, AbilityHoldEvent>
    {
        public HoldSystem()
        {
            super(AbilityHoldEvent.class);
        }

        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(ABILITY_SLOTS_COMPONENT_TYPE);
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull AbilityHoldEvent event)
        {
            Ref<EntityStore> caster = archetypeChunk.getReferenceTo(entityIdx);
            if (event.pressed())
            {
                AbilitySlots slots = archetypeChunk.getComponent(entityIdx, ABILITY_SLOTS_COMPONENT_TYPE);
                CastResult result = AbilityActivator.activate(store, commandBuffer, caster, event.abilityId(),
                        AbilityActivator.Door.HELD, -1.0f, null, event.forced());

                if (result != CastResult.OK && result != CastResult.QUEUED)
                {
                    // The interaction prechecks at press, so this only fires on races —
                    // but a hold that silently does nothing is the worst failure mode.
                    PlayerRef player = store.getComponent(caster, PlayerRef.getComponentType());
                    if (player != null) player.sendMessage(Message.raw("Cannot hold " + event.abilityId() + ": " + result));
                }
            }
            else AbilityActivator.endChannel(store, caster, event.abilityId());
        }
    }

    /**
     * The OnTickInterval door (design doc 4.2): entities whose learned set has no interval
     * trigger pay exactly one cached-bitmask AND per tick; the rest track a per-slot
     * next-fire tick (absolute, never decremented). The slot/scope walk is
     * {@link TriggerDispatch#forEachScope}; only the pacing lives here.
     */
    public static final class IntervalTriggerSystem extends EntityTickingSystem<EntityStore>
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(ABILITY_SLOTS_COMPONENT_TYPE);
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                         @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Ref<EntityStore> owner = archetypeChunk.getReferenceTo(entityIdx);
            if ((AbilityBooks.passiveTriggerMask(store, owner, AbilityDefinitions.generation())
                & TriggerFamily.ON_TICK_INTERVAL.bit()) == 0) return;
            TriggerDispatch.forEachScope(store, owner, TriggerFamily.ON_TICK_INTERVAL.bit(), TriggerDispatch.ALL_SLOTS,
                new IntervalVisitor(store, commandBuffer, owner));
        }

        /**
         * One scope = the ability level (fires the timeline / #main) or one move (casts
         * itself through the full gate/cost/cooldown path); each paces independently. An
         * unmet variant gate skips the fire but still re-arms the timer.
         */
        private static final class IntervalVisitor implements TriggerDispatch.ScopeVisitor
        {
            private final Store<EntityStore> store;
            private final CommandBuffer<EntityStore> commandBuffer;
            private final Ref<EntityStore> owner;
            private final long tick;
            private final int tps;
            /** The owner's live variant bits, resolved lazily at most once per entity tick. */
            private int variantBits = -1;
            /** The owner's loadout for the scope gate, resolved lazily at most once per entity tick. */
            private AbilityLoadout loadout;
            private boolean loadoutRead;

            IntervalVisitor(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> owner)
            {
                this.store = store;
                this.commandBuffer = commandBuffer;
                this.owner = owner;
                this.tick = store.getExternalData().getWorld().getTick();
                this.tps = store.getExternalData().getWorld().getTps();
            }

            @Override
            public void scope(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref, String abilityId,
                              int slot, AbilityProgram program, int level, AbilityProgram.Move move)
            {
                OnTickIntervalTrigger[] triggers = move == null ? program.tickTriggers : move.tickTriggers;
                if (triggers == null || triggers.length == 0) return;
                long next = move == null
                    ? AbilityBooks.nextTriggerTick(access, ref, abilityId)
                    : AbilityBooks.moveNextTriggerTick(access, ref, abilityId, move.index);
                if (tick < next) return;
                int interval = Integer.MAX_VALUE;
                for (OnTickIntervalTrigger trigger : triggers)
                    interval = Math.min(interval, trigger.intervalTicks(level, tps));
                if (next == 0)
                {
                    // First sight: stagger by entity id so auras don't pulse in lockstep.
                    setNext(abilityId, program, move, tick + 1 + (owner.getIndex() % interval));
                    return;
                }
                setNext(abilityId, program, move, tick + interval);
                if (!doorsAllow(triggers, slot)) return;
                if (move == null)
                    AbilityActivator.activate(store, commandBuffer, owner, program.id, AbilityActivator.Door.TRIGGER, -1.0f, null);
                else
                    AbilityActivator.castMove(store, commandBuffer, owner, program.id, move.index, null,
                        SlotRegistry.NONE, -1.0f, AbilityActivator.Door.TRIGGER);
            }

            /** Writes through the tick's own CommandBuffer — re-arming may have to attach the component. */
            private void setNext(String abilityId, AbilityProgram program, AbilityProgram.Move move, long value)
            {
                if (move == null) AbilityBooks.setNextTriggerTick(commandBuffer, owner, abilityId, value);
                else AbilityBooks.setMoveNextTriggerTick(commandBuffer, owner, abilityId, move.index, program.moves.length, value);
            }

            /**
             * The fire-moment gate: any tick door whose scope AND variant mask are both
             * satisfied opens the scope (ungated variants = always). Scope is checked per
             * door for the same reason variants are — one ability may pace a Slotted aura
             * and a Selected pulse off the same interval.
             */
            private boolean doorsAllow(OnTickIntervalTrigger[] triggers, int slot)
            {
                for (OnTickIntervalTrigger trigger : triggers)
                {
                    if (trigger.scopeKind() != Trigger.SCOPE_LEARNED)
                    {
                        if (!loadoutRead)
                        {
                            loadout = store.getComponent(owner, AbilityLoadout.getComponentType());
                            loadoutRead = true;
                        }
                        if (!trigger.scopeAllows(loadout, slot)) continue;
                    }
                    int mask = trigger.variantMask();
                    if (mask == 0) return true;
                    if (variantBits < 0) variantBits = Variants.compute(store, owner);
                    if ((variantBits & mask) == mask) return true;
                }
                return false;
            }
        }
    }

    /**
     * Polls the timing wheel once per tick (design doc 6.4). Store-direct ops run inline here:
     * a TickingSystem executes single-threaded in the tick's exclusive phase, so direct
     * {@code store.*} calls (including the self-flushing structural ops) are safe with no command
     * buffer — the TriggerVolume pattern. Only buffered ops still bounce through one world event
     * whose WorldEventSystem handler is handed a command buffer (the engine consumes it right after).
     * Idle cost: one resource read and two int compares per tick.
     */
    public static class SchedulerSystem extends TickingSystem<EntityStore>
    {
        @Nonnull
        private static final ResourceType<EntityStore, AbilityScheduler> SCHEDULER_COMPONENT_TYPE = AbilityScheduler.getResourceType();

        /** Stateless marker; reused to keep the per-tick path allocation-free. */
        public static final class PollEvent extends EcsEvent
        {
            static final PollEvent INSTANCE = new PollEvent();
        }

        @Override
        public void tick(float deltaTime, int systemIndex, @Nonnull Store<EntityStore> store)
        {
            AbilityScheduler scheduler = store.getResource(SCHEDULER_COMPONENT_TYPE);
            if (scheduler.hasPendingDirect()) scheduler.pollDirect(store.getExternalData().getWorld().getTick(), store);
            if (scheduler.hasPendingBuffered()) store.invoke(PollEvent.INSTANCE);
        }

        /** The command-buffer side of the poll. */
        public static class PollSystem extends WorldEventSystem<EntityStore, PollEvent>
        {
            public PollSystem()
            {
                super(PollEvent.class);
            }

            @Override
            public void handle(@Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull PollEvent event)
            {
                AbilityScheduler scheduler = store.getResource(SCHEDULER_COMPONENT_TYPE);
                scheduler.poll(store.getExternalData().getWorld().getTick(), store, commandBuffer);
            }
        }
    }

    /**
     * Drives the unlock layer's WRITE side. Only entities holding the (transient) AbilityUnlocks
     * requirements component are queried, so idle entities cost nothing. The poll re-checks pending
     * requirements a few times a second (staggered); {@link LevelUpListener} re-checks immediately on
     * a level gain so progression-chained unlocks resolve at once. When an entity's last requirement
     * drains, the component is removed and it leaves the query.
     */
    public static final class UnlockSystem extends EntityTickingSystem<EntityStore>
    {
        @Nonnull
        private static final ComponentType<EntityStore, AbilityUnlocks> ABILITY_UNLOCKS_COMPONENT_TYPE = AbilityUnlocks.getComponentType();

        /** ~0.5s at 20 TPS. */
        private static final int POLL_INTERVAL_TICKS = 10;

        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(ABILITY_SLOTS_COMPONENT_TYPE, ABILITY_UNLOCKS_COMPONENT_TYPE);
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            World world = store.getExternalData().getWorld();
            Ref<EntityStore> entity = archetypeChunk.getReferenceTo(entityIdx);
            // Stagger by entity index so the cohort doesn't all reevaluate on the same tick.
            if ((world.getTick() + entity.getIndex()) % POLL_INTERVAL_TICKS != 0) return;
            AbilityUnlockService.check(commandBuffer, entity);
            dropIfResolved(archetypeChunk, entityIdx, entity, commandBuffer);
        }

        /** Removes the requirements component once everything is unlocked (the entity leaves the poll). */
        static void dropIfResolved(ArchetypeChunk<EntityStore> archetypeChunk, int entityIdx, Ref<EntityStore> entity,
                                   CommandBuffer<EntityStore> commandBuffer)
        {
            AbilityUnlocks unlocks = archetypeChunk.getComponent(entityIdx, ABILITY_UNLOCKS_COMPONENT_TYPE);
            if (unlocks != null && unlocks.isEmpty())
                commandBuffer.tryRemoveComponent(entity, ABILITY_UNLOCKS_COMPONENT_TYPE);
        }

        /** Immediate reevaluation when any ability levels (covers AbilityLevel-chained unlocks). */
        public static final class LevelUpListener extends EntityEventSystem<EntityStore, AbilityLevelUpEvent>
        {
            public LevelUpListener()
            {
                super(AbilityLevelUpEvent.class);
            }

            @Override
            public Query<EntityStore> getQuery() {
                return AbilitiesModule.abilityUnlocksType();
            }

            @Override
            public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                               @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull AbilityLevelUpEvent event)
            {
                Ref<EntityStore> entity = archetypeChunk.getReferenceTo(entityIdx);
                AbilityUnlockService.check(commandBuffer, entity);
                dropIfResolved(archetypeChunk, entityIdx, entity, commandBuffer);
            }
        }
    }
}
