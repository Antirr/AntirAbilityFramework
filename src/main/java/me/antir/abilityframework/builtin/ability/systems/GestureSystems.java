package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.entity.movement.MovementStatesComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.api.events.CastRequest;
import me.antir.abilityframework.builtin.ability.components.AbilityLoadoutComponent;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.components.runtime.input.MovementArbiter;
import me.antir.abilityframework.builtin.ability.data.cast.CastLanes;
import me.antir.abilityframework.builtin.ability.data.cast.Gestures;
import me.antir.abilityframework.builtin.ability.data.cast.Inputs;
import me.antir.abilityframework.builtin.ability.data.cast.MoveStates;
import me.antir.abilityframework.builtin.ability.data.program.MoveBinds;
import me.antir.abilityframework.builtin.ability.data.loadout.LoadoutBar;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityPrograms;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.components.PendingAttach;

import javax.annotation.Nonnull;

/**
 * The polled half of gestures: edges of the engine's movement states (a crouch has no interaction
 * behind it), turned into ordinary presses. Button gestures are delivered by their interaction.
 *
 * <ul>
 * <li>Idle cost, cheapest first: {@link Gestures#watchedMask()} (0 when no content polls anything),
 *     {@link AbilityLoadoutComponent#armedGestureMask()} (0 when nothing equipped watches a state),
 *     and live bits masked to what is armed before the diff.</li>
 * <li>Those are performance gates only. The arm mask is a union over every bar (narrowing it to the
 *     selection would make it change mid-crouch); permission is decided in {@link #fire}.</li>
 * <li>A gesture presses the selected slot, and only if the selected ability binds it.</li>
 * <li>No queue: a resolved gesture dispatches through {@link AbilitySystems#activate} on the tick it
 *     resolved. A sequence waits only when some row on the track wants more taps than have arrived.</li>
 * </ul>
 */
public final class GestureSystems
{
    private GestureSystems() {}

    /** How a gesture-raised request names itself, for {@link CastRequest#source()}. */
    public static final String SOURCE = "Gesture";

    public static void register(ComponentRegistryProxy<EntityStore> registry) {
        registry.registerSystem(new Watch());
    }

    /**
     * Diffs each armed entity's movement bits and dispatches whatever the change completed. Queried on
     * the loadout rather than the arbiter so an entity's first gesture ability can attach one.
     */
    public static final class Watch extends EntityTickingSystem<EntityStore>
    {
        @Nonnull
        private static final Query<EntityStore> QUERY = Archetype.of(
            AbilityLoadoutComponent.getComponentType(), MovementStatesComponent.getComponentType());

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return QUERY;
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            // Gate 1: nothing in the whole content set polls anything.
            if (Gestures.watchedMask() == 0) return;

            AbilityLoadoutComponent loadout = chunk.getComponent(entityIdx, AbilityLoadoutComponent.getComponentType());
            if (loadout == null) return;
            // Install a hot-reloaded layout before reading slots.
            loadout.installIfStale();

            // Gate 2: this entity has nothing equipped that watches a state.
            int armed = loadout.armedGestureMask();
            if (armed == 0) return;

            ComponentType<EntityStore, MovementArbiter> arbiterType = MovementArbiter.getComponentType();
            if (arbiterType == null) return;

            Ref<EntityStore> ref = chunk.getReferenceTo(entityIdx);
            MovementArbiter arbiter = store.getComponent(ref, arbiterType);
            if (arbiter == null)
            {
                // Through ensure, not a put: the press gate may attach one this same tick, and a put
                // would replace the press it parked.
                PendingAttach.attach(commandBuffer, ref, arbiterType, MovementArbiter::new,
                    store.getExternalData().getWorld().getTick());
                return;
            }
            if (!arbiter.fit()) return;

            // Gate 3: states nobody armed never reach the diff.
            int bits = MoveStates.bits(store, ref) & armed;
            int previous = arbiter.lastBits();
            arbiter.setLastBits(bits);

            // Joining, relogging or equipping mid-crouch must not read as a fresh press.
            if (!arbiter.primed())
            {
                arbiter.setPrimed(true);
                return;
            }

            if (bits == previous && !arbiter.anyWaiting()) return;

            long tick = store.getExternalData().getWorld().getTick();
            int tps = Math.max(1, store.getExternalData().getWorld().getTps());

            if (bits != previous) diff(store, commandBuffer, ref, loadout, arbiter, armed, previous, bits, tick, tps);
            if (arbiter.anyWaiting()) resolveExpired(store, commandBuffer, ref, loadout, arbiter, tick, tps);
        }
    }

    // ======================== EDGES ========================
    /** Walks the armed tracks and acts on the ones whose membership actually changed. */
    private static void diff(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                             AbilityLoadoutComponent loadout, MovementArbiter watch, int armed, int previous, int bits,
                             long tick, int tps)
    {
        int tracks = Gestures.trackCount();
        for (int track = 0; track < tracks; track++)
        {
            int mask = Gestures.trackMask(track);
            // A button track, or one this entity arms nothing on.
            if (mask == 0 || (mask & armed) == 0) continue;

            boolean was = (previous & mask) != 0;
            boolean is = (bits & mask) != 0;
            // A handoff inside a multi-state set (walk to sprint) is not a release.
            if (was == is) continue;

            if (is)
            {
                watch.press(track, tick);
                fire(store, commandBuffer, ref, loadout, track, Gestures.ENTER, 0, 0L, tps, true);
                continue;
            }

            long pressedAt = watch.pressedAt(track);
            watch.endPress(track);
            fire(store, commandBuffer, ref, loadout, track, Gestures.EXIT, 0, 0L, tps, false);
            // Exit fires first, so a tap sequence's move never runs before the state's teardown.
            countTap(store, commandBuffer, ref, loadout, watch, track, pressedAt, tick, tps);
        }
    }

    /**
     * A release: extend or start the sequence, then decide whether it can resolve now. Waits only when
     * some row on the track wants more taps than have arrived.
     */
    private static void countTap(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                 Ref<EntityStore> ref, AbilityLoadoutComponent loadout, MovementArbiter watch,
                                 int track, long pressedAt, long tick, int tps)
    {
        int maxTaps = Gestures.trackMaxTaps(track);
        if (maxTaps == 0) return; // no tap row on this track; Enter/Exit already fired

        // Held too long for the loosest row: the sequence dies, so hold-then-tap is not a double tap.
        long heldFor = pressedAt == Long.MIN_VALUE ? Long.MAX_VALUE : tick - pressedAt;
        if (heldFor > ticks(Gestures.trackTapSeconds(track), tps))
        {
            watch.clearSequence(track);
            return;
        }

        long repeat = ticks(Gestures.trackRepeatSeconds(track), tps);
        int count = watch.tap(track, tick, repeat, -1, heldFor);

        if (count >= maxTaps)
        {
            resolve(store, commandBuffer, ref, loadout, watch, track, tick, tps);
            return;
        }
        watch.waitUntil(track, tick + repeat);
    }

    /** Fires any sequence whose repeat window ran out without another tap joining it. */
    private static void resolveExpired(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                       Ref<EntityStore> ref, AbilityLoadoutComponent loadout, MovementArbiter watch,
                                       long tick, int tps)
    {
        int tracks = Gestures.trackCount();
        for (int track = 0; track < tracks; track++)
        {
            if (!watch.isWaiting(track) || tick < watch.resolveAt(track)) continue;
            resolve(store, commandBuffer, ref, loadout, watch, track, tick, tps);
        }
    }

    /**
     * Fires the rows wanting exactly this many taps, then closes the sequence. Exact matching keeps
     * single- and double-tap rows on one state from firing off each other.
     */
    private static void resolve(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                Ref<EntityStore> ref, AbilityLoadoutComponent loadout, MovementArbiter watch,
                                int track, long tick, int tps)
    {
        int count = watch.taps(track);
        long worstHold = watch.seqHold(track);
        watch.clearSequence(track);
        if (count <= 0) return;

        fire(store, commandBuffer, ref, loadout, track, Gestures.TAP, count, worstHold, tps, false);
    }

    /**
     * Raises one press per row on this track that matches the edge and that the selected ability binds.
     *
     * <p>A track is shared by every ability authoring that state, so without the bind check a crouch
     * would press rows owned by unselected abilities, or cast a moveless selected ability's Execute.
     * {@link MoveBinds#binds(int)} is only the structural probe; conditions, stance and unlocks are
     * {@code CastGateSystems}' job. Uses the caster's (modded) table.
     *
     * @param count     taps completed, for a {@link Gestures#TAP} edge
     * @param worstHold the longest press in the sequence, in ticks, checked against tighter row windows
     * @param held      whether the state is still held, so a gesture ending on a press can go straight
     *                  into a charge
     */
    private static void fire(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                             AbilityLoadoutComponent loadout, int track, int edge, int count, long worstHold,
                             int tps, boolean held)
    {
        LoadoutBar bar = loadout.activeBar();
        if (bar == null) return;

        int slot = bar.highlight();
        if (slot < 0) return; // nothing selected

        AbilityKey key = bar.slot(slot);
        if (key.isNone()) return; // selected an empty slot

        ProgramRegistry.Compiled compiled = AbilityPrograms.of(commandBuffer, store, ref, key);
        if (compiled == null) return; // slot names something nothing defines

        MoveBinds binds = compiled.binds();
        if (binds.isEmpty()) return; // a moveless ability answers no gesture

        int end = Gestures.rowEnd(track);
        for (int row = Gestures.rowStart(track); row < end; row++)
        {
            if (Gestures.rowEdge(row) != edge) continue;
            // Identical gestures from different abilities intern to the same input id.
            if (!binds.binds(Gestures.rowInput(row))) continue;
            if (edge == Gestures.TAP)
            {
                if (Gestures.rowTaps(row) != count) continue;
                // The sequence stayed open on the track's loosest window; a tighter row rechecks.
                if (worstHold > ticks(Gestures.rowTapSeconds(row), tps)) continue;
            }
            press(store, commandBuffer, ref, slot, Gestures.rowInput(row), held, Gestures.rowTaps(row));
        }
    }

    /**
     * Dispatches one gesture press, superseding whatever a shorter sequence on the same slot started, so
     * a hold and a double tap coexist without added latency. Forced: {@code "Interruptable": false}
     * guards against the world, not the player changing their mind mid-gesture.
     */
    private static void press(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                              int slot, int input, boolean held, int taps)
    {
        if (taps > 1) supersede(commandBuffer, ref, slot, Inputs.NONE);

        CastRequest request = new CastRequest(store, commandBuffer, ref, SOURCE, CastRequest.Purpose.ACTIVATE);
        request.setSlot(slot).setInput(input).setInputHeld(held);
        AbilitySystems.activate(request);
    }

    /**
     * Ends the cast a shorter sequence on this same slot started, if still running. Slot-scoped, so a
     * crouch cannot cancel a channel started from another button, and narrowed to casts that button
     * started: every key in a kit addresses the same selected slot, so a double tap on one key must
     * not cancel a charge held on another.
     *
     * @param button the physical button the taps were counted on, or {@link Inputs#NONE} for a polled
     *               gesture (slot-wide reach)
     */
    public static void supersede(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref, int slot, int button)
    {
        // Through the runner's hold lookup, which walks every lane (the dodge parks in the mobility lane).
        AbilityCast cast = AbilitySystems.held(commandBuffer, ref, slot, button);
        if (cast == null) return;

        // Only the lane the sequence's own cast stands in.
        AbilitySystems.interrupt(commandBuffer, ref, CastLanes.laneOf(cast), true);
    }

    /** Seconds to whole ticks, never less than one (a zero-tick window would never match). */
    public static long ticks(float seconds, int tps) {
        return Math.max(1L, (long) (seconds * tps));
    }
}
