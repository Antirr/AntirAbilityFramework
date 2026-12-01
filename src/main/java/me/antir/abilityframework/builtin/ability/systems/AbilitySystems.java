package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EcsEvent;
import com.hypixel.hytale.component.system.WorldEventSystem;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.component.system.tick.TickingSystem;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.protocol.MovementDirection;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.components.ValueOverridesComponent;
import me.antir.abilityframework.components.MovementOverrides;
import me.antir.abilityframework.data.Tags;
import me.antir.abilityframework.builtin.ability.api.events.CastEnded;
import me.antir.abilityframework.builtin.ability.api.events.CastEvents;
import me.antir.abilityframework.builtin.ability.api.events.CastPhase;
import me.antir.abilityframework.builtin.ability.api.events.CastRequest;
import me.antir.abilityframework.builtin.ability.api.events.CastStarted;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.actions.phase.Parking;
import me.antir.abilityframework.builtin.ability.data.actions.resource.CooldownCost;
import me.antir.abilityframework.builtin.ability.data.cast.CastArbitration;
import me.antir.abilityframework.builtin.ability.data.cast.CastLanes;
import me.antir.abilityframework.builtin.ability.data.cast.CastSources;
import me.antir.abilityframework.builtin.ability.data.cast.Inputs;
import me.antir.abilityframework.builtin.ability.data.leveling.Progression;
import me.antir.abilityframework.builtin.ability.data.leveling.XpKinds;
import me.antir.abilityframework.builtin.ability.data.keys.ChargeGroups;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.cooldown.CooldownShapes;
import me.antir.abilityframework.builtin.ability.data.keys.Keys;
import me.antir.abilityframework.builtin.ability.data.values.CastScratch;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

/** The framework's systems, and the questions anything else asks of them. */
public final class AbilitySystems
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    /** Guards against a program whose jumps form a cycle taking the world thread with it. */
    private static final int MAX_STEPS_PER_TICK = 1024;

    /**
     * Ticks a held input may go unrefreshed before the runner reads it as released. Two absorbs the
     * ordering between the interaction pass and the cast pass.
     */
    private static final int HOLD_GRACE_TICKS = 2;

    /** Cast ids are only compared, so one monotonic source serves every caster. */
    private static final AtomicInteger NEXT_CAST_ID = new AtomicInteger(1);

    private AbilitySystems() {}

    // ======================== QUERIES ========================
    /**
     * "Something is parked in the MAIN lane" as a system query (free: it is the archetype). A dash in
     * the mobility lane does not count as busy casting ({@link CastLanes}).
     */
    public static final Query<EntityStore> PARKED_QUERY =
        Archetype.of(CastLanes.castType(CastLanes.MAIN));

    /**
     * A cast parked in any lane: the tick loop's query, also used by {@code CastGateSystems.RulesGate}.
     * An OR query rather than one system per lane because the registry allows one instance per system
     * class and many systems order themselves {@code AFTER AbilitySystems.Cast.class}.
     */
    private static final Query<EntityStore> PARKED_ANY_LANE = CastLanes.parkedAnyLane();

    // ======================== CAST ========================
    /**
     * The whole cast lifecycle: one system, one query, and the sole structural mutator of parked casts
     * (which is what avoids CommandBuffer re-entrancy).
     *
     * <ul>
     * <li>A cast that never parks resolves in the tick that raised it and gains no components, so
     *     {@code AbilityCast} (clock included) is the only cross-tick shape.</li>
     * <li>Walks every {@link CastLanes} lane in order, so a dash and the chant it left advance in the
     *     same pass.</li>
     * </ul>
     */
    public static final class Cast extends EntityTickingSystem<EntityStore>
    {
        @Override
        public Query<EntityStore> getQuery() {
            return PARKED_ANY_LANE;
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            for (int lane = 0; lane < CastLanes.COUNT; lane++)
            {
                tickLane(entityIdx, chunk, store, commandBuffer, lane);
            }
        }

        /**
         * One lane's parked cast, advanced. An {@code interrupt} from another lane breaks the victim's
         * {@code cast.duration.castId} first, so a lane reached later this tick hits the stale-clock guard.
         */
        private static void tickLane(int entityIdx, ArchetypeChunk<EntityStore> chunk, Store<EntityStore> store,
                                     CommandBuffer<EntityStore> commandBuffer, int lane)
        {
            AbilityCast cast = chunk.getComponent(entityIdx, CastLanes.castType(lane));
            if (cast == null) return;

            // Interrupted earlier this tick, its removal only queued; the broken id makes it self-heal.
            if (cast.duration.castId != cast.castId) return;

            Ref<EntityStore> owner = chunk.getReferenceTo(entityIdx);
            Program program = cast.program;
            if (program == null)
            {
                end(commandBuffer, owner, lane);
                return;
            }

            long tick = store.getExternalData().getWorld().getTick();
            // A hold nobody refreshes has ended (the release edge is the fast path; this bounds a
            // missing edge). A frozen hold (the client took the mouse for a cursor) is refreshed, so
            // the normal grace starts when the freeze lapses.
            if (cast.frozenUntil > tick) cast.heldTick = tick;
            else if (cast.inputHeld && cast.slot >= 0 && tick - cast.heldTick > HOLD_GRACE_TICKS)
                cast.inputHeld = false;

            // withEnd: this loop ends parked casts, so work deferred to the ending (an owed cooldown)
            // has somewhere to land.
            AbilityContext ctx = context(commandBuffer, owner, cast, tick,
                store.getExternalData().getWorld().getTps()).withEnd();

            // Cast-stage values read live state: re-resolved once per tick, never per victim.
            CastScratch.refreshIfStale(ctx, program.castValues(), tick);

            if (resume(ctx, program)) return;

            finish(ctx, program);
            end(commandBuffer, owner, lane);
        }
    }

    // ======================== GATHER ========================
    /** Signals that at least one cast source has something. Stateless and reused. */
    public static final class GatherEvent extends EcsEvent
    {
        static final GatherEvent INSTANCE = new GatherEvent();
    }

    /**
     * The once-per-tick probe that starts the Gather stage by invoking {@link Dispatch}. A plain
     * {@code TickingSystem} has no command buffer, and activating a cast attaches components; since it
     * does not hold the processing lock, {@code store.invoke} from here is allowed (from an
     * entity-ticking system it would throw).
     */
    public static final class Gather extends TickingSystem<EntityStore>
    {
        @Override
        public void tick(float deltaTime, int systemIndex, @Nonnull Store<EntityStore> store)
        {
            if (CastSources.hasPending(store)) store.invoke(GatherEvent.INSTANCE);
        }
    }

    /**
     * Runs every request a world-side source raised this tick. Only a pump: all policy runs inside the
     * {@link CastRequest} dispatch. Interactions dispatch their own requests and never come through here.
     */
    public static final class Dispatch extends WorldEventSystem<EntityStore, GatherEvent>
    {
        public Dispatch()
        {
            super(GatherEvent.class);
        }

        @Override
        public void handle(@Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull GatherEvent event)
        {
            for (CastRequest request : CastSources.gather(store, commandBuffer))
            {
                if (request != null) activate(request);
            }
        }
    }

    // ======================== EXECUTION ========================
    /**
     * Runs a program from a program counter: the entire execution model.
     *
     * <p>Each instruction's fall-through is written before it runs, so a jump is one field write. A
     * parking instruction leaves the flow at {@link AbilityContext#PARK} and the counter stays on it:
     * that is the whole suspension mechanism.
     *
     * @return true when the program parked and the cast should persist
     */
    public static boolean run(AbilityContext ctx, Program program, int from)
    {
        AbilityCast cast = ctx.cast();
        int pc = from;
        int steps = 0;

        while (pc >= 0 && pc < program.length())
        {
            if (++steps > MAX_STEPS_PER_TICK)
            {
                LOGGER.atWarning().log("ability: program '%s' ran %d instructions in one tick;"
                    + " ending the cast", program.id(), MAX_STEPS_PER_TICK);
                ctx.stop(AbilityContext.END_INTERRUPTED);
                return false;
            }

            IAction action = program.at(pc);
            // Re-arm before a phase writes its own clock, or the previous phase's fields would resolve
            // it on the tick it parked. A phase that reads the hold starts from when the button went
            // down (AbilityCast#holdCredit), so a HoldToCast wait is not charged twice; a windup in
            // front passes the credit along.
            if (action instanceof Parking phase)
            {
                long credit = phase.readsHold() ? cast.takeHoldCredit() : 0L;
                ctx.duration().restart(cast.castId, ctx.tick() - credit);
            }

            ctx.pc = pc + 1;
            ctx.flow = AbilityContext.RUN;
            action.execute(ctx);

            if (ctx.flow == AbilityContext.PARK)
            {
                cast.pc = pc;
                // Naming is the runner's job; nothing that parks carries a name.
                int tag = program.tagAt(pc);
                ctx.duration().tag = tag;
                // Fired here: the runner only reaches a parking instruction on the tick a cast arrives.
                CastEvents.fire(ctx, new CastPhase(cast.castId, program.key(), program, pc, tag));
                return true;
            }
            if (ctx.flow == AbilityContext.STOP) return false;

            pc = ctx.pc;
        }
        return false;
    }

    /**
     * Advances the instruction a cast is parked on, and runs on from it if it resolved.
     *
     * @return true when the cast is still parked afterwards
     */
    public static boolean resume(AbilityContext ctx, Program program)
    {
        AbilityCast cast = ctx.cast();
        if (!(program.atOrNull(cast.pc) instanceof Parking parking))
        {
            ctx.stop(AbilityContext.END_INTERRUPTED);
            return false;
        }

        ctx.pc = cast.pc + 1;
        ctx.flow = AbilityContext.PARK;
        parking.advance(ctx);

        if (ctx.flow == AbilityContext.PARK) return true;
        if (ctx.flow == AbilityContext.STOP) return false;
        return run(ctx, program, ctx.pc);
    }

    // ======================== ACTIVATION ========================
    /**
     * Puts a request through the gates and, if it survives them, runs it. The single activation door:
     * every source (press, trigger, NPC, block, command) builds a {@link CastRequest} and calls this.
     *
     * <ul>
     * <li>The dispatch is the gate: costs, cooldowns and host systems cancel the request; this only
     *     knows a cancelled request does not run.</li>
     * <li>Components are attached only if the program parks, so an inline program and a refused cast
     *     leave nothing behind.</li>
     * </ul>
     *
     * @return the request, carrying the verdict: {@link CastRequest#castable()},
     *         {@link CastRequest#blocked()} and {@link CastRequest#notes()}
     */
    public static CastRequest activate(CastRequest request)
    {
        if (request == null) return null;

        Ref<EntityStore> caster = request.caster();
        if (!caster.isValid()) return request;

        if (!(request.access() instanceof CommandBuffer<EntityStore> commandBuffer))
        {
            LOGGER.atWarning().log("ability: a cast was activated with a plain Store; a running cast"
                + " attaches components and needs a CommandBuffer. The request is dropped");
            return request;
        }

        // Before the gates read the cooldown rows: a level or mod may have widened a row's pool since
        // it was armed, and a newly existing charge must be spendable now (CooldownShapes#settle).
        World world = request.store().getExternalData().getWorld();
        CooldownShapes.settle(commandBuffer, caster, world.getTick(), world.getTps());

        // Resolve, gate, observe: one synchronous dispatch on the buffer already in hand.
        commandBuffer.invoke(caster, request);

        // Checked before asking for the context, so a refused cast never allocates one.
        AbilityContext ctx = request.isCancelled() ? null : request.context();
        if (ctx == null)
        {
            AbilityKey ability = request.ability();
            // An empty slot denies with no ability: nothing to announce. A pending (parked) press has
            // not been refused either; announcing would fire a refusal effect before the real cast
            // (PressGateSystems).
            if (ability != null && !request.isPending())
            {
                CastEvents.fire(commandBuffer, caster,
                    new CastEnded(0, ability, request.program(), AbilityContext.END_REFUSED, request.blocked()));
            }
            return request;
        }

        Program program = request.program();
        AbilityCast cast = ctx.cast();

        // Every gate has passed, so end the casts this one cuts now, before its first instruction runs,
        // so Finally blocks cannot interleave. Refusals were already answered by
        // CastGateSystems.RulesGate. Not forced: a phase with "Interruptable": false still refuses.
        CastArbitration.Verdict verdict = CastArbitration.evaluate(commandBuffer, caster, program);
        if (verdict.cutsAnything())
        {
            for (int lane = 0; lane < CastLanes.COUNT; lane++)
            {
                if (verdict.cuts(lane)) interrupt(commandBuffer, caster, lane, false);
            }
        }

        boolean parked = run(ctx, program, 0);

        if (parked)
        {
            // The lane this cast parks in: main unless the program declares one (CastLanes).
            int lane = program.lane();

            // One parked cast per lane: whatever was parked there is ended properly (Finally, owed
            // cooldown, CastEnded), not silently replaced. The id compare makes a repeat a no-op.
            displace(commandBuffer, caster, lane, cast.castId);

            // The instances the program wrote become the components; nothing is copied.
            commandBuffer.putComponent(caster, CastLanes.castType(lane), cast);
        }

        CastEvents.fire(ctx, new CastStarted(cast.castId, program.key(), program, cast.level, cast.slot, parked));

        // Here rather than a CastStarted listener: this is exactly a real, gated activation. Programs
        // run without activation (marker reactions, constructs, level hooks) never reach it. Probes
        // never get this far, but the flag is re-checked since the grant is durable.
        if (!ctx.probing && Progression.anyDeclares(XpKinds.CAST))
        {
            Progression.earn(commandBuffer, caster, ctx.tick(), ctx.tps(), XpKinds.CAST, program.key(), 1.0f);
        }
        // A cast resolved inline is already over; its CastEnded must fire here.
        if (!parked) finish(ctx, program);
        return request;
    }

    // ======================== RUNNING ON AN ENTITY ========================
    /**
     * Builds an execution for a program running on an entity that pressed nothing (a construct's
     * behaviour). The entity is the caster; everything downstream is identical to a cast.
     */
    public static AbilityContext contextOn(ComponentAccessor<EntityStore> access, Ref<EntityStore> entity,
                                           Program program, int level, long tick, int tps)
    {
        // Slot and button keep their unpressed defaults (-1, NONE): nothing was pressed.
        AbilityCast cast = newCast(program, tick);
        cast.moveIndex = 0;
        cast.level = Math.max(1, level);

        AbilityContext ctx = context(access, entity, cast, tick, tps);
        CastScratch.fill(ctx, program.castValues(), tick);
        return ctx;
    }

    /**
     * The same, on a cast the caller keeps across beats, so the
     * {@link me.antir.abilityframework.builtin.ability.data.query.QueryResult} buffers stay sized and a
     * sweep allocates nothing. The context is still built fresh: it holds this tick's
     * {@code CommandBuffer}.
     */
    public static AbilityContext contextOn(ComponentAccessor<EntityStore> access, Ref<EntityStore> entity,
                                           Program program, int level, long tick, int tps,
                                           AbilityCast cast)
    {
        // Only when the program changed: key binding and scratch are sized off it.
        if (cast.program != program)
        {
            cast.program = program;
            cast.abilityId = program.abilityId();
            cast.bindKeys(program.declaredKeys());
            cast.scratch = CastScratch.allocate(program.castValueCount());
        }

        // Stable for the cast's life: schedules and owed cooldowns key on it. Ids start at 1.
        if (cast.castId == 0) cast.castId = NEXT_CAST_ID.getAndIncrement();
        cast.level = Math.max(1, level);
        cast.slot = -1;
        cast.button = Inputs.NONE;
        cast.reuse(tick);

        cast.duration.restart(cast.castId, tick);

        AbilityContext ctx = context(access, entity, cast, tick, tps);
        CastScratch.fill(ctx, program.castValues(), tick);
        return ctx;
    }

    /**
     * Runs a program on an entity, attaching the cast components only if it parks.
     *
     * @return whether it parked and will be resumed by the tick loop
     */
    public static boolean startOn(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity,
                                  Program program, int level, long tick, int tps)
    {
        if (program == null || program.isEmpty() || !entity.isValid()) return false;

        AbilityContext ctx = contextOn(commandBuffer, entity, program, level, tick, tps);
        if (!run(ctx, program, 0)) return false;

        int lane = program.lane();
        commandBuffer.putComponent(entity, CastLanes.castType(lane), ctx.cast());
        return true;
    }

    // ======================== INPUT HOLD ========================
    // A press activates and an edge releases; nothing per-press is stored. The cast a button started
    // is found by its slot (and button, and bar). A tap is the same path: it parks on the first charge
    // segment and exits at tier 0 when the edge arrives.
    /**
     * Refreshes a live hold. Idempotent; called every tick of an interaction. A hold that stops being
     * refreshed is swept by {@link Cast#tick} ({@link AbilityCast#heldTick}).
     *
     * @param slot the input slot doing the holding; a cast started from a different one is left alone
     */
    public static void hold(ComponentAccessor<EntityStore> access, Ref<EntityStore> caster, int slot, long tick) {
        hold(access, caster, slot, Inputs.NONE, tick);
    }

    /**
     * The same, for a caller that knows which BUTTON is doing the holding.
     *
     * @param button the physical button, or {@link Inputs#NONE} to match whatever raised the cast
     */
    public static void hold(ComponentAccessor<EntityStore> access, Ref<EntityStore> caster, int slot,
                            int button, long tick)
    {
        refresh(held(access, caster, slot, button), tick);
    }

    /**
     * The same, matched on bar too. Required for roots with a {@code Fallback}: a fall-through cast's
     * slot number means something else on its own bar ({@link AbilityCast#bar}).
     */
    public static void hold(ComponentAccessor<EntityStore> access, Ref<EntityStore> caster, int slot,
                            int button, @Nullable String bar, long tick)
    {
        refresh(heldOn(access, caster, slot, button, bar), tick);
    }

    private static void refresh(@Nullable AbilityCast cast, long tick)
    {
        if (cast == null) return;

        cast.inputHeld = true;
        cast.heldTick = tick;
    }

    /**
     * Ends a hold; the only thing that clears {@link AbilityCast#inputHeld} from outside the runner.
     * Runs nothing: the parked phase reads the flag on its next advance, so every way a hold ends
     * converges on one branch in the phase.
     *
     * @param cancelled the input was abandoned rather than released: a charge aborts instead of firing
     * @return whether a live cast was holding this slot
     */
    public static boolean release(ComponentAccessor<EntityStore> access, Ref<EntityStore> caster, int slot,
                                  boolean cancelled) {
        return release(access, caster, slot, Inputs.NONE, cancelled);
    }

    /**
     * The same, matched on button: every button in a kit addresses the same selected slot, so a
     * slot-only match lets one button release another's hold.
     *
     * @param button the physical button, or {@link Inputs#NONE} to match whatever raised the cast
     */
    public static boolean release(ComponentAccessor<EntityStore> access, Ref<EntityStore> caster, int slot,
                                  int button, boolean cancelled) {
        return release(access, caster, slot, button, null, false, cancelled);
    }

    /**
     * The same, matched on bar too (the counterpart to
     * {@link #hold(ComponentAccessor, Ref, int, int, String, long)}), so releasing the technique key
     * cannot end a fall-through punch.
     */
    public static boolean release(ComponentAccessor<EntityStore> access, Ref<EntityStore> caster, int slot,
                                  int button, @Nullable String bar, boolean cancelled) {
        return release(access, caster, slot, button, bar, true, cancelled);
    }

    private static boolean release(ComponentAccessor<EntityStore> access, Ref<EntityStore> caster, int slot,
                                   int button, @Nullable String bar, boolean barKnown, boolean cancelled)
    {
        AbilityCast cast = barKnown ? heldOn(access, caster, slot, button, bar)
            : held(access, caster, slot, button);
        if (cast == null) return false;

        // A frozen hold ignores the edge: the client let go (a cursor page opened), not the player.
        // Still true: a cast was found and is holding.
        if (cast.frozenUntil > tickOf(access)) return true;

        cast.inputHeld = false;
        cast.inputCancelled = cancelled;
        return true;
    }

    /**
     * Holds the MAIN lane cast's input open until {@code untilTick} whatever the client reports, for a
     * caller about to take the player's hands off the controls (a cursor page over a channel). A
     * smaller deadline shortens it; a past tick thaws it ({@link AbilityCast#frozenUntil}).
     *
     * @return whether a live cast was found
     */
    public static boolean freeze(ComponentAccessor<EntityStore> access, Ref<EntityStore> caster, long untilTick)
    {
        // Main lane only: a dash is too short for a menu to interrupt its hold.
        AbilityCast cast = access.getComponent(caster, CastLanes.castType(CastLanes.MAIN));
        if (cast == null) return false;

        cast.frozenUntil = untilTick;
        return true;
    }

    /** The world clock behind an accessor, for a check that has no tick of its own in hand. */
    private static long tickOf(ComponentAccessor<EntityStore> access)
    {
        Store<EntityStore> store = access instanceof Store<EntityStore> direct ? direct
            : access instanceof CommandBuffer<EntityStore> buffer ? buffer.getStore() : null;
        return store != null ? store.getExternalData().getWorld().getTick() : Long.MAX_VALUE;
    }

    /**
     * Whether a live cast raised from this slot still has its input down. A slot key asks before
     * unselecting: clearing the cursor mid-hold would orphan the hold. Scoped to the bar the slot
     * counts against, so a swing parked on the combat deck does not read as the technique slot held.
     */
    public static boolean holding(ComponentAccessor<EntityStore> access, Ref<EntityStore> caster, int slot,
                                  @Nullable String bar)
    {
        AbilityCast cast = heldOn(access, caster, slot, Inputs.NONE, bar);
        return cast != null && cast.inputHeld;
    }

    /**
     * The live cast a slot started, or null. A cast that never parked has no component (no hold to
     * end); a scripted cast (slot -1) is nobody's to release.
     */
    @Nullable
    static AbilityCast held(ComponentAccessor<EntityStore> access, Ref<EntityStore> caster, int slot,
                            int button)
    {
        if (caster == null || !caster.isValid()) return null;

        // Every lane: the dodge key is holdable and its cast parks in the mobility lane.
        for (int lane = 0; lane < CastLanes.COUNT; lane++)
        {
            AbilityCast cast = access.getComponent(caster, CastLanes.castType(lane));
            if (cast == null || cast.slot < 0 || cast.slot != slot) continue;

            // An unnamed button on either side matches anything (scripted/NPC casts, callers that do
            // not know the key); only two named buttons can mismatch.
            if (cast.button == Inputs.NONE || button == Inputs.NONE || cast.button == button) return cast;
        }
        return null;
    }

    /**
     * The same, also matched on bar. Equality, not the permissive rule: null means the focused bar on
     * both sides.
     */
    @Nullable
    private static AbilityCast heldOn(ComponentAccessor<EntityStore> access, Ref<EntityStore> caster, int slot,
                                      int button, @Nullable String bar)
    {
        AbilityCast cast = held(access, caster, slot, button);
        return cast != null && Objects.equals(cast.bar, bar) ? cast : null;
    }

    /**
     * Answers "could this be cast right now" through the same event and gates as a real cast, so a
     * readout (HUD, NPC choice, tooltip) cannot promise a cast the gate would refuse. The Observe stage
     * runs too, so notes ride the probe. Nothing is committed: gate checks are side-effect free by
     * contract and no observational event is raised.
     *
     * @param abilityId the ability to test, or null to let the loadout resolve {@code slot}
     * @return the request, carrying {@link CastRequest#castable()}, {@link CastRequest#blocked()},
     *         {@link CastRequest#remaining()} and {@link CastRequest#notes()}
     */
    public static CastRequest precheck(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                       Ref<EntityStore> caster, @Nullable String abilityId, int slot)
    {
        CastRequest probe = new CastRequest(store, commandBuffer, caster, "Probe", CastRequest.Purpose.PROBE)
            .setAbilityId(abilityId)
            .setSlot(slot);
        if (abilityId != null) probe.setFixed(true);

        if (caster.isValid()) commandBuffer.invoke(caster, probe);
        return probe;
    }

    /**
     * A context belonging to no cast, for a condition asked before there is one (a bind condition, an
     * input policy judging a press). Empty program, bare cast; runs per policied press, so kept cheap.
     */
    public static AbilityContext buildDetachedContext(ComponentAccessor<EntityStore> access,
                                                      Ref<EntityStore> caster, long tick, int tps)
    {
        AbilityCast cast = newCast(Program.EMPTY, tick);
        cast.heldTick = tick;
        return context(access, caster, cast, tick, tps);
    }

    /**
     * Builds the cast and the context a run happens in, without attaching anything. Only called by
     * {@link CastRequest#context()}, so a probe and an activation cannot see a different level, scratch
     * or override version.
     */
    public static AbilityContext buildContext(CastRequest request, Program program)
    {
        Store<EntityStore> store = request.store();
        long tick = store.getExternalData().getWorld().getTick();

        AbilityCast cast = newCast(program, tick);
        cast.moveIndex = request.moveIndex();
        cast.level = request.level();
        cast.slot = request.slot();
        // The bar the slot counts against (AbilityCast#bar).
        cast.bar = request.bar();
        // The physical button, not request.input(): gestures and modifiers rewrite the input.
        cast.button = request.button();
        // Stamped once from the press, so a lunge stays a lunge if the player turns.
        cast.direction = request.direction().getValue();
        // A press with no movement key reads None; a travel move substitutes Program.defaultDirection.
        // Here, in the shared builder, so a gate reading Dir. and the launch agree.
        if (cast.direction == MovementDirection.None.getValue()) cast.direction = program.defaultDirection();
        cast.inputHeld = request.inputHeld();
        cast.heldTick = tick;
        cast.holdCredit = request.holdCredit();

        // withEnd: an activation always reaches finish(), so an owed cooldown can wait for it.
        AbilityContext ctx = context(request.access(), request.caster(), cast, tick,
            store.getExternalData().getWorld().getTps()).withEnd();
        ctx.seedTarget(request.seededTarget());

        CastScratch.fill(ctx, program.castValues(), tick);
        seedAim(ctx, request.takenAim());
        return ctx;
    }

    /** A fresh cast of {@code program} from {@code tick}: a new id, its keys bound, its scratch sized, its clock started. */
    private static AbilityCast newCast(Program program, long tick)
    {
        AbilityCast cast = new AbilityCast();
        cast.castId = NEXT_CAST_ID.getAndIncrement();
        cast.program = program;
        cast.abilityId = program.abilityId();
        cast.startTick = tick;
        cast.bindKeys(program.declaredKeys());
        cast.scratch = CastScratch.allocate(program.castValueCount());
        cast.duration.restart(cast.castId, tick);
        return cast;
    }

    /** A context over a cast and its clock, carrying the caster's value overrides. */
    private static AbilityContext context(ComponentAccessor<EntityStore> access, Ref<EntityStore> caster,
                                          AbilityCast cast, long tick, int tps)
    {
        return new AbilityContext(access, caster, cast,
            access.getComponent(caster, ValueOverridesComponent.getComponentType()), tick, tps);
    }

    /**
     * Writes the press-time look into the cast, as if the move began with {@code TakeAim}. Only a
     * waiting input policy supplies one (the cast starts ticks after the press). A move on such a button
     * must not begin with its own {@code TakeAim}; the compiler declares the keys
     * ({@code AbilityCompiler.aimKeysFor}). The derived projections are computed here because the value
     * layer has no sqrt, abs or max.
     */
    private static void seedAim(AbilityContext ctx, @Nullable float[] aim)
    {
        if (aim == null) return;

        float x = aim[0];
        float y = aim[1];
        float z = aim[2];
        ctx.set(Keys.AIM_X, x, null);
        ctx.set(Keys.AIM_Y, y, null);
        ctx.set(Keys.AIM_Z, z, null);
        // The look is stored normalised, so its horizontal length is the cosine of the pitch.
        ctx.set(Keys.AIM_LEVEL, (float) Math.sqrt(x * x + z * z), null);
        ctx.set(Keys.AIM_UP, Math.max(0.0f, y), null);
        ctx.set(Keys.AIM_DOWN, Math.max(0.0f, -y), null);
    }

    // ======================== ENDING ========================
    /**
     * The one place a cast is over: runs the teardown, then announces it. Every ending funnels here
     * (end of program, release, unpaid upkeep, refusal, {@link #interrupt}), so a teardown is never
     * skipped. The flow is cleared for the teardown and restored after.
     */
    private static void finish(AbilityContext ctx, Program program)
    {
        // A probe commits nothing.
        if (ctx.probing) return;

        // Before the teardown, so a Finally that refunds or shortens the lockout has a row. Armed on
        // every ending, or ending your own cast would bypass it (CooldownCost).
        CooldownCost.armOwed(ctx);

        ActionList teardown = program.teardown();
        if (!teardown.isEmpty())
        {
            byte flow = ctx.flow;
            int pc = ctx.pc;
            ctx.flow = AbilityContext.RUN;
            teardown.run(ctx);
            ctx.flow = flow;
            ctx.pc = pc;
        }

        AbilityCast cast = ctx.cast();

        // After the teardown (a Finally may still read the bend), before CastEnded. Covers the exits
        // a charge cannot see (AbilityCast.movementSource).
        if (cast.movementSource != null)
        {
            MovementOverrides.clear(ctx.getStore(), ctx.getCasterRef(), ctx.tick(), cast.movementSource);
            cast.movementSource = null;
        }

        // The spend, regardless of outcome: a chain that feeds an ability is spent by being used,
        // not by working, else charge-fail-retry keeps a full charge forever. A banking chain never
        // sets the flag. After the teardown so a Finally can read the charge; spent off whichever
        // entity the chain was written to (AbilityCast.chargeSubject).
        if (cast.spendCharge)
        {
            ChargeGroups.spend(ctx.chargeData(cast.chargeSubject), ctx.chargeGroup());
            cast.spendCharge = false;
            cast.chargeSubject = null;
        }

        CastEvents.fire(ctx, new CastEnded(cast.castId, program.key(), program, ctx.endReason, ctx.blocked));
    }

    /**
     * Ends whatever was parked in {@code lane} before {@code castId} took its slot. Forced:
     * {@code "Interruptable": false} is a claim against the world, not against the same entity starting
     * something else, and the old components are about to be overwritten anyway.
     */
    private static void displace(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> owner, int lane, int castId)
    {
        AbilityCast standing = commandBuffer.getComponent(owner, CastLanes.castType(lane));
        if (standing == null || standing.castId == castId) return;

        interrupt(commandBuffer, owner, lane, true);
    }

    /**
     * Stops everything this entity is doing, in every lane (stagger, stun, dispel, death). The teardown
     * runs via {@link #finish}.
     *
     * @param force ignore {@code "Interruptable": false}
     * @return whether anything at all was stopped
     */
    public static boolean interrupt(CommandBuffer<EntityStore> commandBuffer, @Nullable Ref<EntityStore> owner, boolean force)
    {
        return interrupt(commandBuffer, owner, -1, null, force);
    }

    /** The same, for one lane. See {@link CastLanes}. */
    public static boolean interrupt(CommandBuffer<EntityStore> commandBuffer, @Nullable Ref<EntityStore> owner,
                                    int lane, boolean force)
    {
        return interrupt(commandBuffer, owner, lane, null, force);
    }

    /**
     * Stops what this entity is doing, narrowed to a lane and to a kind of ability (so a dash can cut a
     * punch but leave a channel).
     *
     * @param lane   the lane to stop, or negative for every lane
     * @param filter tags the parked ability must carry at least one of, or null for anything; matched
     *               verbatim against the expanded declaration ({@code a.b} catches {@code a.b.c})
     * @return whether anything was actually stopped
     */
    public static boolean interrupt(CommandBuffer<EntityStore> commandBuffer, @Nullable Ref<EntityStore> owner,
                                    int lane, @Nullable Tags filter, boolean force)
    {
        if (lane >= 0) return interruptLane(commandBuffer, owner, lane, filter, force);

        boolean stopped = false;
        for (int each = 0; each < CastLanes.COUNT; each++)
        {
            stopped |= interruptLane(commandBuffer, owner, each, filter, force);
        }
        return stopped;
    }

    private static boolean interruptLane(CommandBuffer<EntityStore> commandBuffer, @Nullable Ref<EntityStore> owner,
                                         int lane, @Nullable Tags filter, boolean force)
    {
        if (owner == null || !owner.isValid()) return false;

        AbilityCast cast = commandBuffer.getComponent(owner, CastLanes.castType(lane));
        if (cast == null) return false;
        AbilityCast.Duration schedule = cast.duration;

        Program program = cast.program;
        // Filter first: an ability the filter does not name was never addressed.
        if (filter != null && !filter.isEmpty() && (program == null || !filter.containsAny(program.tags())))
            return false;

        // Stale clock or already stopped this tick: the id compare makes a double interrupt harmless.
        if (program == null || schedule.castId != cast.castId) return false;
        if (!force && !schedule.interruptable) return false;

        AbilityContext ctx = context(commandBuffer, owner, cast,
            commandBuffer.getExternalData().getWorld().getTick(),
            commandBuffer.getExternalData().getWorld().getTps()).withEnd();
        ctx.endReason = AbilityContext.END_INTERRUPTED;

        // Break the id before the teardown: it may re-enter here for this entity while the removal is
        // only queued.
        schedule.castId = 0;

        finish(ctx, program);
        end(commandBuffer, owner, lane);
        return true;
    }

    /**
     * Ends a cast in one lane (its clock goes with it). {@code tryRemove} because another path may have
     * queued the same removal this tick.
     */
    private static void end(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> owner, int lane)
    {
        commandBuffer.tryRemoveComponent(owner, CastLanes.castType(lane));
    }
}
