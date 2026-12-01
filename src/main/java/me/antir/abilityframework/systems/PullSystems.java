package me.antir.abilityframework.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.protocol.ChangeVelocityType;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.physics.systems.IVelocityModifyingSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.components.PulledBy;
import me.antir.abilityframework.util.VelocityUtil;
import org.joml.Vector3d;

import javax.annotation.Nonnull;

/**
 * What drives a {@link PulledBy} lease: one drag, re-solved every tick, until the catch arrives or
 * the clock gives up.
 *
 * <p>An {@link EntityTickingSystem} over a component almost nobody has, so it costs one archetype
 * walk over a near-empty query. It runs EVERY TICK and not on a pulse, which is the difference
 * between a drag and a shove: a pull sampled at a pulse rate is an impulse at that rate, and every
 * complaint a gravity well ever attracts starts there.
 *
 * <p>The verb that arms it is {@code Pull}; the arithmetic it is made of is
 * {@link VelocityUtil#pull}. This class owns only the part neither of those can: the clocks, the
 * band, and the three ways a claim ends.
 */
public final class PullSystems
{
    private PullSystems() {}

    /**
     * Drags every claimed body toward its anchor, and lets go when it arrives or runs out of clock.
     *
     * <h2>The victim is moved with a {@code Set}, which is a statement of ownership</h2>
     * For as long as the lease rides, the pull decides where this body is going. That is the whole
     * guarantee: arrival does not depend on what else the victim was doing, and adding to a run-up
     * would break exactly that. It is also why a pull ends cleanly rather than fading — see
     * {@link #release}.
     *
     * <h2>A velocity-modifying system, so the write lands on the tick it was solved for</h2>
     * The engine's three velocity-instruction systems (player, NPC, generic) all run after every
     * {@link IVelocityModifyingSystem} and clear the list as they drain it. Unordered, this could run
     * after them and have its {@code Set} flown a tick late, against a position the body had already
     * left: the step clamp that lands it exactly on the stop range then lands it past it, the next
     * tick finds it inside and holds, and the late write carries it on again. That is a stutter at
     * the end of every drag, and on a well that holds its catch it never ends.
     */
    public static final class Drag extends EntityTickingSystem<EntityStore> implements IVelocityModifyingSystem
    {
        private final Query<EntityStore> query = PulledBy.getComponentType();

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return query;
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            PulledBy pull = chunk.getComponent(entityIdx, PulledBy.getComponentType());
            if (pull == null) return;

            Ref<EntityStore> victim = chunk.getReferenceTo(entityIdx);
            if (victim == null) return;

            long tick = store.getExternalData().getWorld().getTick();

            // Checked before anything is read, but NOT decremented here: see the clock note below.
            // A pull toward a fixed spot has no anchor to lose; one toward an entity ends with it.
            Ref<EntityStore> anchor = pull.anchor;
            boolean spot = anchor == null && pull.point != null;
            if (pull.timeout <= 0.0f || (!spot && (anchor == null || !anchor.isValid())))
            {
                release(commandBuffer, victim, pull, tick);
                return;
            }

            // Hooked. The victim is claimed and nothing else may pull them, but the drag has not
            // started, which is the beat a hook animation or a snare effect plays in.
            if (pull.delay > 0.0f)
            {
                pull.delay -= deltaTime;
                pull.timeout -= deltaTime;
                if (pull.delay > 0.0f) return;
            }

            TransformComponent anchorAt = spot ? null : commandBuffer.getComponent(anchor, TransformComponent.getComponentType());
            TransformComponent victimAt = commandBuffer.getComponent(victim, TransformComponent.getComponentType());
            if ((!spot && anchorAt == null) || victimAt == null)
            {
                release(commandBuffer, victim, pull, tick);
                return;
            }

            Vector3d anchorPos = spot ? pull.point : anchorAt.getPosition();
            Vector3d destination = new Vector3d(anchorPos).add(0.0, pull.up, 0.0);

            // Seeded on the first tick that drags rather than at attach time, so a delayed pull bows
            // over the distance it is actually about to cover. The arc is a fraction of this number.
            if (pull.initialDistance <= 0.0)
            {
                double dx = destination.x - victimAt.getPosition().x();
                double dz = destination.z - victimAt.getPosition().z();
                pull.initialDistance = Math.max(0.001, Math.sqrt(dx * dx + dz * dz));
            }

            // WHICH BAND, measured to the anchor's ORIGIN and not to the aim point. A band is the
            // same circle a sweep of that radius draws, so an author who writes one number on the
            // damage query and the same number here gets ONE boundary. Measuring to the destination
            // instead would quietly move the band by whatever Up was set to, and a well whose bite
            // and whose grip disagree by a block and a half is not a thing anyone can tune.
            double bandDistance = anchorPos.distance(victimAt.getPosition());
            float activeTime = pull.timeAt(bandDistance);

            // CROSSING IN TIGHTENS THE DEADLINE, AND NOTHING EVER LOOSENS IT. Both clamps are a min,
            // which is what keeps the band out of the trap Pull's rearm note describes: a deadline
            // that can be pushed back hands the solve a shrunken gap against a full clock, and the
            // result is not a stronger pull but an exponential crawl. Tightening only is monotone and
            // cannot do that, so a body entering the bite speeds up and a body leaving it coasts out
            // on the clock it already had rather than sagging.
            if (pull.remaining > activeTime) pull.remaining = activeTime;

            float liveTimeout = activeTime * (float) VelocityUtil.PULL_TIMEOUT;
            if (pull.timeout > liveTimeout) pull.timeout = liveTimeout;

            // Solved against what the clock WOULD be, and committed below only if this tick actually
            // dragged. See the clock note.
            float next = Math.max(0.0f, pull.remaining - deltaTime);

            double cap = pull.maxSpeedAt(bandDistance);
            if (pull.ease > 0.0f) cap = ramp(commandBuffer, victim, pull, cap, deltaTime);

            VelocityUtil.Pulling step = VelocityUtil.pull(commandBuffer, victim, destination,
                pull.stopRange, pull.arc, pull.minSpeedAt(bandDistance), cap,
                next, pull.initialDistance, deltaTime, tick);

            // HOLDING is not arrival and is certainly not failure: the body is close enough that
            // nothing needs writing THIS tick. Keeping the lease is what makes a well a hold rather
            // than a cycle — a catch that sags out of range is taken again on the next tick, where
            // dropping the lease would leave it to gravity until the next sweep came round, which at
            // half a second a beat is several blocks of falling and then another haul back up.
            pull.holding = step == VelocityUtil.Pulling.HOLDING;
            // A spot is a destination, not a keeper: arriving at it is the end of the drag, and holding
            // there would pin a blinking caster in the air until something else claimed them.
            if (step == VelocityUtil.Pulling.ENDED || (spot && pull.holding))
            {
                release(commandBuffer, victim, pull, tick);
                return;
            }

            // THE CLOCKS ONLY RUN WHILE THE PULL IS DRAGGING, and that is the whole of why a held
            // body used to be dropped out of nowhere. Both of them time the DRAG — how long it may
            // take, and how long before it gives up trying — and neither is a lifetime for the claim.
            // Left running while the pull was merely holding station, they counted down over a victim
            // that had already arrived and then released it on the deadline: a body sitting against
            // the anchor, carried fine, suddenly let go and falling, every clock's-worth of seconds on
            // the dot. Frozen here, a catch is held for as long as it stays caught and the clock is
            // spent only on travel.
            if (step == VelocityUtil.Pulling.HOLDING)
            {
                // Recharged rather than merely frozen, so the next drag is a whole drag. A catch that
                // sags back out of range on the dregs of an old clock would be solved against almost
                // no time at all, which asks for the entire gap in one tick. Recharged to the BAND's
                // clock, because a body held against the anchor is by definition inside the band.
                pull.remaining = activeTime;
                pull.timeout = liveTimeout;
                return;
            }

            pull.remaining = next;
            pull.timeout -= deltaTime;

            // The deadline is the END of the drag, not the moment it starts cheating to make up for
            // lost ground. Past it the solve would ask for the whole remaining gap in a single tick,
            // which is a victim who crawls and then teleports — so a pull that has spent its clock
            // lets go wherever it got to, and the next sweep to find that body starts a fresh one.
            if (pull.remaining <= 0.0f || pull.timeout <= 0.0f)
            {
                release(commandBuffer, victim, pull, tick);
            }
        }

        /**
         * The cap this tick may use under the pull's {@link PulledBy#ease}: one tick further up the ramp.
         *
         * <p>Handed to the solve AS its cap, which outranks the floor there, so a wind-up is a wind-up
         * even in a band whose floor would otherwise start the body at speed. The ramp climbs by its
         * own count rather than by the body's measured speed: a player's position arrives unevenly,
         * and a ceiling read off it would drop to nothing on every tick no packet came in.
         */
        private static double ramp(CommandBuffer<EntityStore> commands, Ref<EntityStore> victim,
                                   PulledBy pull, double cap, float dt)
        {
            double full = cap > 0.0 ? cap : VelocityUtil.MAX_PULL_SPEED;
            if (pull.ceiling < 0.0) pull.ceiling = Math.min(full, VelocityUtil.current(commands, victim).length());

            pull.ceiling = Math.min(full, pull.ceiling + full / pull.ease * dt);
            return pull.ceiling;
        }

        /**
         * Lets go: the lease comes off, and the victim is stopped where they are if the pull asked
         * for it.
         *
         * <p>The zeroing is a {@code Set} with no resistance, which is the only write that reaches
         * core motion rather than the client's split-velocity overlay. That is exactly why it is
         * optional — it cancels the victim's fall along with the drag, which is capture for a well
         * and a bug for a yank.
         */
        private static void release(CommandBuffer<EntityStore> commands, Ref<EntityStore> victim,
                                    PulledBy pull, long tick)
        {
            commands.tryRemoveComponent(victim, PulledBy.getComponentType());
            if (pull.stopOnRelease)
            {
                // Zero is zero on every axis, so there is nothing for an NPC correction to scale even
                // if a Set were the kind of write that gets scaled. See PulledBy.
                VelocityUtil.apply(commands, victim, new Vector3d(), ChangeVelocityType.Set, null, 0.0, tick);
            }
        }
    }
}
