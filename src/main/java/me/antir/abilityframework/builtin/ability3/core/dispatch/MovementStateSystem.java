package me.antir.abilityframework.builtin.ability3.core.dispatch;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.entity.movement.MovementStatesComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import me.antir.abilityframework.builtin.ability3.component.book.AbilitySlots;
import me.antir.abilityframework.builtin.ability3.core.TriggerDispatch;
import me.antir.abilityframework.builtin.ability3.core.triggers.OnMovementStateTrigger;
import me.antir.abilityframework.builtin.ability3.core.triggers.OnMovementStateTrigger.Edge;
import me.antir.abilityframework.builtin.ability3.core.triggers.TriggerFamily;

import javax.annotation.Nonnull;

/**
 * The movement-state edge detector behind {@link OnMovementStateTrigger}: diffs the entity's
 * {@link Variants} movement mask against last tick's and dispatches Enter/Exit/Tap for every
 * watched state SET whose membership changed.
 *
 * <p>Reading the SAME {@link Variants#movementBits} the variant gate reads is the point — a
 * door and a gate can never disagree about what "Sprinting" means.
 *
 * <p><b>Sets, not states.</b> Edges are computed on set MEMBERSHIP: a door watching
 * {@code [Walking, Running, Sprinting]} sees one press when the entity enters any of them and
 * one release when it leaves all of them. The engine's motion tiers are mutually exclusive and
 * sprint is forward-only, so a single-state door on Sprinting can only fire while running
 * forward — watching the union is what makes a movement-key door omnidirectional, and it
 * subsumes by construction the mutual suppression a two-signal detector would otherwise need.
 *
 * <p>Thresholds live on each DOOR, not here, so two abilities can disagree about how long a tap
 * is. Debounce is tracked per set AND edge, so a release stamping Exit can't swallow the Tap
 * that accompanies it.
 *
 * <p><b>Tap sequences.</b> Releases accumulate into a per-set sequence which resolves to ONE
 * count, firing only the doors asking for exactly that many taps — so a double tap never trips
 * the single-tap door on its way through. Resolution is immediate once the count reaches the
 * most any armed door wants; only a sequence that could still grow waits out the repeat window.
 *
 * <p><b>Drift.</b> A door may also bound how far the entity TRAVELLED during a press
 * ({@code MaxDrift}), which duration cannot express. Presses are followed rather than measured
 * endpoint to endpoint, so stepping out and back still counts as movement. The position read is
 * gated on the entity actually having such a door, so books that never ask pay nothing.
 */
public final class MovementStateSystem extends EntityTickingSystem<EntityStore>
{
    @Nonnull
    private static final Query<EntityStore> QUERY = Query.and(
        AbilitySlots.getComponentType(), MovementStatesComponent.getComponentType());

    @Nonnull
    @Override
    public Query<EntityStore> getQuery() {
        return QUERY;
    }

    @Override
    public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        Ref<EntityStore> ref = chunk.getReferenceTo(entityIdx);
        int bits = Variants.movementBits(store, ref);

        MovementStateWatch watch = store.getComponent(ref, MovementStateWatch.getComponentType());
        if (watch == null)
        {
            // First sight — attach and pick the diff up next tick, once the buffer flushes. The
            // initial mask lands via the priming branch below, so no edge fires for state the
            // entity was already in.
            commandBuffer.addComponent(ref, MovementStateWatch.getComponentType(), new MovementStateWatch());
            return;
        }

        double now = watch.advance(deltaTime);
        int previous = watch.lastBits();
        watch.setLastBits(bits);

        // Joining (or relogging) mid-sprint must not read as a fresh press.
        if (!watch.primed())
        {
            watch.setPrimed(true);
            return;
        }

        if (bits != previous)
        {
            // Which SETS this entity's doors watch is a property of its book, so it is read from
            // the doors themselves — only on a state change, never per idle tick.
            int[] masks = SETS_TL.get();
            int sets = collectSets(store, commandBuffer, ref, watch, masks);
            for (int i = 0; i < sets; i++)
            {
                int mask = masks[i];
                boolean was = (previous & mask) != 0;
                boolean is = (bits & mask) != 0;
                if (was == is) continue; // includes a tier handoff INSIDE the set — not an edge

                int slot = watch.slotFor(mask);
                if (is)
                {
                    watch.setEnteredAt(slot, now);
                    if (watch.driftWatched()) anchor(store, ref, watch, slot);
                    dispatch(store, commandBuffer, ref, watch, slot, mask, now, Edge.Enter, door -> true);
                    continue;
                }
                // Sample once more before the press closes: the release tick's position is part of it.
                double drift = watch.driftWatched() ? sample(store, ref, watch, slot) : 0.0;
                dispatch(store, commandBuffer, ref, watch, slot, mask, now, Edge.Exit, door -> true);
                countTap(store, commandBuffer, ref, watch, slot, mask, now, drift);
                watch.endPress(slot);
            }
        }
        else if (watch.driftWatched() && watch.anyPressed())
        {
            // Travel accrues between edges, so an open press has to be followed, not just measured
            // end to end. Gated twice over: only entities whose doors ask about drift, only while
            // something is actually held.
            sampleAll(store, ref, watch);
        }

        // A set that didn't change this tick may still have a sequence timing out.
        if (watch.hasPending()) resolveExpired(store, commandBuffer, ref, watch, now);
    }

    /**
     * Scratch for the distinct state sets an entity's doors watch. Sound because entity ticking
     * is per-thread-serial within a system and the buffer never escapes the tick.
     */
    private static final ThreadLocal<int[]> SETS_TL = ThreadLocal.withInitial(() -> new int[MovementStateWatch.sets()]);

    /**
     * Gathers the distinct masks watched by this entity's doors into {@code buffer}, and on the
     * same walk refreshes whether any of them guards travel — which is why the drift flag can be
     * trusted at press time: a set can only be entered on a tick that ran this.
     */
    private static int collectSets(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                                   MovementStateWatch watch, int[] buffer)
    {
        int[] count = new int[1];
        boolean[] drift = new boolean[1];
        // A matcher that never matches: this walks the entity's compiled doors to read what they
        // watch without firing anything (TriggerDispatch is the only seam onto that walk).
        TriggerDispatch.dispatch(store, commandBuffer, ref, TriggerFamily.ON_MOVEMENT_STATE.bit(),
            (trigger, level, siteBit, move) ->
            {
                if (!(trigger instanceof OnMovementStateTrigger door)) return false;
                if (door.maxDriftSquared() > 0.0) drift[0] = true;
                int mask = door.stateMask();
                for (int i = 0; i < count[0]; i++)
                    if (buffer[i] == mask) return false;
                if (count[0] < buffer.length) buffer[count[0]++] = mask;
                return false;
            },
            null, null, TriggerDispatch.ALL_SLOTS);
        watch.setDriftWatched(drift[0]);
        return count[0];
    }

    /** Anchors a slot's press at the entity's current position, if it has one to read. */
    private static void anchor(Store<EntityStore> store, Ref<EntityStore> ref, MovementStateWatch watch, int slot)
    {
        TransformComponent transform = store.getComponent(ref, TransformComponent.getComponentType());
        if (transform == null) return; // no position to measure against: the guard simply won't apply
        Vector3d position = transform.getPosition();
        watch.startPress(slot, position.x, position.y, position.z);
    }

    /** Folds the current position into one slot's press and returns its worst squared drift. */
    private static double sample(Store<EntityStore> store, Ref<EntityStore> ref, MovementStateWatch watch, int slot)
    {
        TransformComponent transform = store.getComponent(ref, TransformComponent.getComponentType());
        if (transform == null) return 0.0;
        Vector3d position = transform.getPosition();
        return watch.observePress(slot, position.x, position.y, position.z);
    }

    /** The idle-tick path: one component read for every open press on the entity. */
    private static void sampleAll(Store<EntityStore> store, Ref<EntityStore> ref, MovementStateWatch watch)
    {
        TransformComponent transform = store.getComponent(ref, TransformComponent.getComponentType());
        if (transform == null) return;
        Vector3d position = transform.getPosition();
        for (int slot = 0; slot < MovementStateWatch.sets(); slot++)
            watch.observePress(slot, position.x, position.y, position.z);
    }

    /**
     * A release: extend (or start) the tap sequence, then decide whether it can resolve now.
     * The wait is only taken when some armed door wants MORE taps than have arrived — with
     * nothing but single-tap doors the sequence resolves immediately, no added latency.
     */
    private static void countTap(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                                 MovementStateWatch watch, int slot, int mask, double now, double drift)
    {
        double heldFor = now - watch.enteredAt(slot);
        double sinceTap = now - watch.lastTapAt(slot);

        Demand demand = demandOf(store, commandBuffer, ref, mask, heldFor, drift);
        if (demand.maxTaps == 0) return; // held too long, travelled too far, or nothing watches taps

        // Too slow to join the open sequence: this press starts a new one.
        boolean continues = sinceTap <= demand.repeatSeconds;
        int count = continues ? watch.tapCount(slot) + 1 : 1;
        watch.setTapCount(slot, count);
        watch.setLastTapAt(slot, now);
        // The sequence is only as clean as its dirtiest press, so a door's guard holds across all
        // of them — a stationary double tap can't be half-walked.
        watch.setSeqDrift(slot, continues ? Math.max(watch.seqDrift(slot), drift) : drift);

        if (count >= demand.maxTaps)
        {
            resolve(store, commandBuffer, ref, watch, slot, mask, now);
            return;
        }
        watch.setResolveAt(slot, now + demand.repeatSeconds);
    }

    /** Fires any sequence whose repeat window has run out without another tap joining it. */
    private static void resolveExpired(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                                       MovementStateWatch watch, double now)
    {
        for (int slot = 0; slot < MovementStateWatch.sets(); slot++)
        {
            double at = watch.resolveAt(slot);
            if (at == Double.NEGATIVE_INFINITY || now < at) continue;
            resolve(store, commandBuffer, ref, watch, slot, watch.setMask(slot), now);
        }
    }

    /** Fires the doors wanting EXACTLY this many taps, then closes the sequence. */
    private static void resolve(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                                MovementStateWatch watch, int slot, int mask, double now)
    {
        int count = watch.tapCount(slot);
        double drift = watch.seqDrift(slot);
        watch.setTapCount(slot, 0);
        watch.setSeqDrift(slot, 0.0);
        watch.clearResolveAt(slot);
        watch.setLastTapAt(slot, Double.NEGATIVE_INFINITY);
        if (count <= 0) return;
        dispatch(store, commandBuffer, ref, watch, slot, mask, now, Edge.Tap,
            door -> door.taps() == count && (door.maxDriftSquared() <= 0.0 || drift <= door.maxDriftSquared()));
    }

    /** What the entity's ARMED tap doors for one set currently ask of a release. */
    private record Demand(int maxTaps, double repeatSeconds) {}

    /**
     * The most taps any armed door on this set wants (0 = none applies to a release this long),
     * and the widest repeat window among them — the sequence must stay open long enough to
     * satisfy the most patient door watching it.
     */
    private static Demand demandOf(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                                   int mask, double heldFor, double drift)
    {
        int[] maxTaps = new int[1];
        double[] repeat = new double[1];
        TriggerDispatch.dispatch(store, commandBuffer, ref, TriggerFamily.ON_MOVEMENT_STATE.bit(),
            (trigger, level, siteBit, move) ->
            {
                if (!(trigger instanceof OnMovementStateTrigger door)) return false;
                if (door.stateMask() != mask || door.edge() != Edge.Tap) return false;
                if (heldFor > door.tapSeconds()) return false;
                // A door this press already fails must not hold the sequence open on its behalf.
                if (door.maxDriftSquared() > 0.0 && drift > door.maxDriftSquared()) return false;
                if (door.taps() > maxTaps[0]) maxTaps[0] = door.taps();
                if (door.repeatSeconds() > repeat[0]) repeat[0] = door.repeatSeconds();
                return false;
            },
            null, null, TriggerDispatch.ALL_SLOTS);
        return new Demand(maxTaps[0], repeat[0]);
    }

    /** A per-door filter, evaluated on top of the shared set/edge/debounce plumbing. */
    private interface DoorFilter
    {
        boolean accepts(OnMovementStateTrigger door);
    }

    /**
     * Dispatches one edge and reports whether any door took it, stamping that (set, edge)'s
     * debounce only on an actual match — an edge nobody watches leaves no trace.
     */
    private static boolean dispatch(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                                    MovementStateWatch watch, int slot, int mask, double now, Edge edge, DoorFilter filter)
    {
        double since = now - watch.lastFireAt(slot, edge.ordinal());
        boolean[] fired = new boolean[1];
        TriggerDispatch.dispatch(store, commandBuffer, ref, TriggerFamily.ON_MOVEMENT_STATE.bit(),
            (trigger, level, siteBit, move) ->
            {
                if (!(trigger instanceof OnMovementStateTrigger door)) return false;
                if (door.stateMask() != mask || door.edge() != edge) return false;
                if (!filter.accepts(door)) return false;
                if (since < door.debounceSeconds()) return false;
                fired[0] = true;
                return true;
            },
            null, null, TriggerDispatch.ALL_SLOTS);

        if (fired[0]) watch.setLastFireAt(slot, edge.ordinal(), now);
        return fired[0];
    }
}
