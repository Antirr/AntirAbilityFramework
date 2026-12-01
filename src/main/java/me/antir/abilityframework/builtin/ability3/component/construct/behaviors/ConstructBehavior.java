package me.antir.abilityframework.builtin.ability3.component.construct.behaviors;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.BehaviorRegistry;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.core.program.ConstructProgram;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * A per-construct capability (design doc 8.8) that is ITSELF a queryable ECS component — the
 * construct specialization axis, registry-dispatched from a {@code "Behaviors"} array. A veil is a
 * construct with a Barrier behavior, a domain adds a SureHit beside it, a projectile carries the
 * Projectile behavior, an orb Orbits its owner, and so on.
 *
 * <p>Each behavior is its own {@link Component}, mirroring the {@code Marker} family: one component
 * per type, each independently archetype-queryable, so a system can tick "every construct that
 * homes" without touching the ones that don't — instead of a shared system walking a
 * {@code ConstructBehavior[]} of cold refs on every construct. Decoded instances are prototypes;
 * {@link #clone()} produces the per-spawn instance that carries runtime state.
 *
 * <p>Two ways a behavior is HANDLED coexist, both on the behavior's own per-spawn component — the
 * behavior instance carries its runtime state either way, so there is never a separate companion:
 * <ul>
 * <li><b>Ticked:</b> override {@link #tick}; a per-type {@code ConstructBehaviorSystem} drives it,
 * placed in a {@link Stage} (and optionally before/after sibling behaviors) so ordering is explicit
 * — Homing steers before the projectile integrates, Orbit layers on top of FollowOwner. Right for
 * cheap per-construct brains.</li>
 * <li><b>System-backed:</b> leave {@code tick} defaulted and set {@link #ownsLifecycle()}; a
 * dedicated, possibly parallel system keyed on this behavior's OWN component type does the work and
 * owns its lifecycle (Projectile → {@code AbilityProjectileSystem}, Barrier → {@code BarrierSystems}).
 * The heavy runtime state lives on the behavior itself; {@link #onAttach} only wires spawn-time
 * siblings (the engine {@code Projectile} marker, a {@code Sequencer} lifetime) and arms it.</li>
 * </ul>
 *
 * <p>A third, degenerate kind never attaches: a <b>bake-time config sibling</b> read off the compiled
 * program during {@link #bake} (SureHit, folded into the Barrier's program) — a {@code "Behaviors"}
 * entry for authoring only. {@link BehaviorRegistry#typeOrNull} returns null for it, so the
 * spawn-time attach fan-out skips it.
 */
public interface ConstructBehavior extends Component<EntityStore>
{
    /**
     * When a ticked behavior runs, relative to the projectile's motion integration. Core makeup
     * (lifetime, reservoir, area) is not part of this axis — it brackets the whole set. Stages are
     * realized as engine {@code SystemGroup}s chained in registration order; a behavior's per-type
     * system joins its stage's group.
     */
    enum Stage
    {
        /** Adjust heading before motion resolves — Homing, Controlled steer the velocity. */
        Steer,
        /** Drive position/velocity — FollowOwner carries the anchor; the projectile integrates here. */
        Motion,
        /** Layer on top of motion — Orbit circles the anchor FollowOwner just moved. */
        PostMotion,
        /** Everything else — gaze-pause, owner-look follow. */
        Effect
    }

    Class<?>[] NONE = new Class<?>[0];

    /**
     * This behavior's component type, looked up by class from the {@link BehaviorRegistry}. A default
     * so a behavior only has to be registered, not to restate its type; instance-scoped (not a static
     * accessor) so it is reachable through the erased type variable in generic attach/tick code.
     */
    default ComponentType<EntityStore, ? extends ConstructBehavior> getComponentType() {
        return BehaviorRegistry.typeOf(getClass());
    }

    /** Which stage a ticked behavior runs in; ignored by system-backed behaviors. */
    default Stage stage() {
        return Stage.Effect;
    }

    /** Behavior types this one's system must run AFTER (finer than {@link #stage}); e.g. Orbit after FollowOwner. */
    default Class<?>[] runsAfter() {
        return NONE;
    }

    /** Behavior types this one's system must run BEFORE. */
    default Class<?>[] runsBefore() {
        return NONE;
    }

    /** Resolve/validate authored fields at definition link time (prototypes only). */
    default void link(LinkContext ctx) {}

    /**
     * Flatten any authored action lists into the construct's shared instruction array
     * (prototypes only; mirror of {@code Action.compileChildren}).
     */
    default void compileChildren(ProgramBuilder builder) {}

    /**
     * Post-compile hook on the PROTOTYPE, after the construct's program is built: capture
     * whatever runtime flyweight this behavior needs (the compiled program, sibling behaviors found
     * via {@code program.behaviors}) onto the prototype itself.
     */
    default void bake(ConstructProgram program) {}

    /** A fresh per-spawn instance (decoded objects are shared prototypes); resets runtime state. */
    @Override
    Component<EntityStore> clone();

    /**
     * True when this behavior's dedicated system owns the construct's LIFECYCLE — lifetime expiry and
     * the OnTick heartbeat (Barrier: BarrierSystems collapse it; Projectile: {@code onAttach} arms
     * it). BuilderSystem then skips its generic sequencer scheduling so the two never race.
     */
    default boolean ownsLifecycle() {
        return false;
    }

    /**
     * The spawned construct's holder is being assembled (pre-add), with this behavior already a
     * component on it — install runtime companions for a dedicated system here. Invoked by
     * BuilderSystem for every behavior present, whatever spawn path built the holder. (The engine's
     * component-add reaction does NOT fire for components present at spawn, only for adds to a live
     * entity, so this explicit hook is how spawn-time behaviors get their attach.)
     */
    default void onAttach(Holder<EntityStore> holder, Store<EntityStore> store, Construct construct) {}

    /** Per-tick brain, driven by this behavior's ConstructBehaviorSystem; leave defaulted for system-backed behaviors. */
    default void tick(float dt, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> construct) {}

    /**
     * Something asked this construct to go away for a reason that is NOT its own lifetime running out
     * — today the owner-lost policy (death, logout, removal), routed here by {@code ConstructDespawn}.
     * A lifecycle-owning behavior overrides this to end the construct the way ITS system understands:
     * a Barrier collapses gracefully (blocks restore, clash ledger hands off, OnCollapse runs) instead
     * of being yanked out of the store. Return true when handled; false falls through to the generic
     * path (delayed Sequencer removal, or an immediate {@code removeEntity}).
     *
     * <p>{@code delayTicks > 0} is a grace period, not a suggestion: the behavior schedules its own
     * end that far out and returns immediately. Must be idempotent — owner death and the owner's later
     * removal both reach here.
     */
    default boolean despawn(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                            Ref<EntityStore> construct, int delayTicks) {
        return false;
    }

    /**
     * The construct left the store (expiry, kill, unload) — tear down anything this behavior set up
     * beyond its own state (VFX, registrations). Invoked by BuilderSystem with the departing holder.
     */
    default void onRemoved(Store<EntityStore> store, Holder<EntityStore> holder) {}
}
