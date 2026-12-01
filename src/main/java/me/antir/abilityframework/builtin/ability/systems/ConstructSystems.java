package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.component.*;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.RefSystem;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.api.events.ConstructBuilt;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructMotion;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Structure;
import me.antir.abilityframework.builtin.ability.data.query.sources.Aim;
import me.antir.abilityframework.builtin.ability.data.world.Blocks;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.constructEntity.Carry;
import me.antir.abilityframework.builtin.ability.data.constructEntity.ConstructEntityBody;
import me.antir.abilityframework.builtin.ability.data.constructEntity.ConstructEntityDefinition;
import me.antir.abilityframework.builtin.ability.data.constructEntity.ConstructPulse;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.builtin.ability.data.registry.ConstructEntityRegistry;
import me.antir.abilityframework.builtin.ability.data.constructEntity.EndHandler;
import me.antir.abilityframework.builtin.ability.data.constructEntity.EndReason;
import me.antir.abilityframework.builtin.ability.data.constructEntity.OwnerEnd;
import me.antir.abilityframework.builtin.ability.data.constructEntity.Placement;
import me.antir.abilityframework.builtin.ability.data.keys.Keys;
import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.builtin.ability.data.program.AbilityStates;
import me.antir.abilityframework.builtin.ability.data.actions.state.SetState;
import me.antir.abilityframework.builtin.ability.data.program.Program;

import javax.annotation.Nonnull;

public final class ConstructSystems
{
    protected static final ComponentType<EntityStore, ConstructEntity> CONSTRUCT_ENTITY_TYPE = ConstructEntity.getComponentType();

    /**
     * Everything a construct does on its own: come alive, pulse, lapse, and outlive its owner or not.
     * One system for every construct; each stores absolute due ticks, so an idle one costs two compares.
     */
    public static final class Tick extends EntityTickingSystem<EntityStore>
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(CONSTRUCT_ENTITY_TYPE);
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            ConstructEntity construct = chunk.getComponent(entityIdx, CONSTRUCT_ENTITY_TYPE);
            if (construct == null || construct.ended) return;

            ConstructEntityDefinition definition = ConstructEntityRegistry.of(construct.def);
            if (definition == null) return;

            Ref<EntityStore> self = chunk.getReferenceTo(entityIdx);
            long tick = store.getExternalData().getWorld().getTick();
            int tps = store.getExternalData().getWorld().getTps();

            // First sight: a buffered add's reference is not valid until the flush.
            if (construct.spawnTick == 0L)
            {
                construct.spawnTick = tick;
                construct.restoreLifetime(tick, tps);
                if (construct.pulseTicks > 0) construct.nextPulseTick = tick + construct.pulseTicks;

                // Born into its default state, so that state's OnEnter must run (e.g. a default
                // "Move: Travel"). Before OnSpawn, so a spawn list can override the motion.
                enter(commandBuffer, self, construct, definition, tick, tps);

                AbilitySystems.startOn(commandBuffer, self, definition.onSpawn(), construct.level, tick, tps);
                return;
            }

            // Before the lost-owner test and every tick the owner is missing: a construct off disk is
            // often waiting for a player still logging in.
            construct.relinkOwner(store.getExternalData());

            if (construct.hasLostOwner() && construct.onOwnerEnd != OwnerEnd.KEEP)
            {
                end(commandBuffer, self, construct, definition,
                    construct.reasonForOwnerEnd(EndReason.OWNER_LOST), tick, tps);
                return;
            }

            if (construct.expiryTick != Long.MAX_VALUE && tick >= construct.expiryTick)
            {
                end(commandBuffer, self, construct, definition, EndReason.EXPIRED, tick, tps);
                return;
            }

            // Before movement and pulse, so a closing dome sees what its own OnBuilt just marked. Asked
            // when any of OnBuilt, a guaranteed (marked) pulse row, or a Java listener wants it.
            if (!definition.onBuilt().isEmpty() || definition.guaranteed()
                || ConstructBuilt.Listeners.any())
                built(commandBuffer, self, construct, definition, tick, tps);

            // Movement before the pulse, so a pulse's sweep sees this tick's position.
            if (!move(commandBuffer, self, construct, definition, tick, tps)) return;

            // Before the pulse, so a state that lost its footing (a Held orb dropped) gets no extra beat.
            settle(commandBuffer, self, construct, definition, tick, tps);

            pulse(commandBuffer, self, construct, definition, tick, tps);
        }

        /**
         * Drops a construct out of any state whose {@code While} has stopped holding, following the
         * fallback chain like {@link AbilityStates#settle} (bounded by the state count). A construct
         * with no guarded state pays one mask test.
         */
        private static void settle(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self,
                                   ConstructEntity construct, ConstructEntityDefinition definition,
                                   long tick, int tps)
        {
            AbilityStates states = definition.states();
            if (!states.anyGuarded()) return;

            for (int hop = 0; hop < states.count(); hop++)
            {
                int state = construct.state;
                if (!states.isGuarded(state)) return;

                AbilityContext ctx = AbilitySystems.contextOn(commandBuffer, self, Program.EMPTY,
                    construct.level, tick, tps);
                if (states.holds(ctx, state)) return;

                int to = states.fallback(state);
                if (to == AbilityStates.UNKNOWN || to == state) return;

                // No ability: SetState targets the construct's own state (SetState#execute).
                SetState.to(AbilityKey.NONE, states.name(to)).execute(ctx);

                // The write did not take; stop.
                if (construct.state == state) return;
            }
        }

        /**
         * Runs the default state's {@code OnEnter} on the tick this construct comes alive; SetState and
         * Tell only run it for states the construct is moved into.
         */
        private static void enter(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self,
                                  ConstructEntity construct, ConstructEntityDefinition definition,
                                  long tick, int tps)
        {
            ActionList onEnter = definition.states().onEnter(construct.state);
            if (onEnter.isEmpty()) return;

            onEnter.run(AbilitySystems.contextOn(commandBuffer, self, Program.EMPTY,
                construct.level, tick, tps));
        }

        /**
         * Pays out {@code OnBuilt} and the {@link ConstructBuilt} listeners the first tick the
         * construct's structure has finished writing. The flag lives on the {@link Structure} so it saves
         * with it; a construct with no structure never fires (the compiler reports such an OnBuilt).
         */
        private static void built(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self,
                                  ConstructEntity construct, ConstructEntityDefinition definition,
                                  long tick, int tps)
        {
            Structure structure = commandBuffer.getComponent(self, Structure.getComponentType());
            if (structure == null || structure.built || structure.phase == Structure.BUILDING) return;

            structure.built = true;

            // Authored OnBuilt first, then the Java listeners.
            if (!definition.onBuilt().isEmpty())
            {
                AbilityContext ctx = AbilitySystems.contextOn(commandBuffer, self, Program.EMPTY,
                    construct.level, tick, tps);
                definition.onBuilt().run(ctx);
            }

            ConstructBuilt.Listeners.fire(commandBuffer, self, construct, tick);
        }

        /**
         * Advances a moving construct and ends one that has run into the world. The transform is
         * written directly; physics would add mass, gravity and a landing animation.
         *
         * @return whether the construct is still alive afterwards
         */
        private static boolean move(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self,
                                    ConstructEntity construct, ConstructEntityDefinition definition, long tick, int tps)
        {
            ConstructMotion motion = commandBuffer.getComponent(self, ConstructMotion.getComponentType());
            if (motion == null || !motion.isMoving()) return true;

            TransformComponent transform = commandBuffer.getComponent(self, TransformComponent.getComponentType());
            if (transform == null) return true;

            Vector3d at = new Vector3d(transform.getPosition());
            float step = 1.0f / Math.max(1, tps);
            // The path a trailing carve walks back along (VolumeSource "Trail").
            motion.remember(at.x, at.y, at.z, tick);

            if (motion.mode == ConstructMotion.ORBIT)
            {
                Ref<EntityStore> anchor = motion.anchor != null ? motion.anchor : construct.owner;
                Vector3d ring = ringPoint(commandBuffer, anchor, motion, tick, tps);
                // Anchor gone: hang where last seen; OnOwnerEnd decides its fate.
                if (ring == null) return true;

                double wasX = at.x;
                double wasY = at.y;
                double wasZ = at.z;
                at.set(ring);
                motion.observed(at.x - wasX, at.y - wasY, at.z - wasZ, tps);
                transform.setPosition(at);
                // No faceAnchor: a bead on a ring is not aimed and would snap round with the owner's head.
                return true;
            }

            if (motion.mode == ConstructMotion.FOLLOW)
            {
                Ref<EntityStore> anchor = motion.anchor != null ? motion.anchor : construct.owner;
                Vector3d ride = ridePoint(commandBuffer, anchor, motion.distance,
                    motion.followUp, motion.followRight);
                // Anchor gone: hang where last seen.
                if (ride == null) return true;

                double wasX = at.x;
                double wasY = at.y;
                double wasZ = at.z;
                close(at, ride, motion, step);
                // What the orb did (read by Aim: Motion). A release does not use it: it mixes in the
                // player's movement and smoothing lag.
                motion.observed(at.x - wasX, at.y - wasY, at.z - wasZ, tps);
                // What the crosshair did, which a release wants; taken from the look so the anchor's
                // movement drops out.
                Vector3d look = lookOf(commandBuffer, anchor);
                if (look != null) motion.swept(look.x, look.y, look.z, motion.distance, tps);
                transform.setPosition(at);
                // A held construct looks where its holder looks: its head is what its own rays, carves
                // and Travels read, so a pulse sweeping forward while aimed sweeps where the player aims.
                faceAnchor(commandBuffer, self, anchor, definition.body());
                return true;
            }

            if (motion.gravity != 0.0f) motion.vy -= motion.gravity * step;
            at.add(motion.vx * step, motion.vy * step, motion.vz * step);

            // Arrival is checked before the block test and snaps exactly onto the point (overshoot
            // would misplace a blast); also covers destinations in open air.
            if (motion.arrived(at.x, at.y, at.z))
            {
                at.set(motion.toX, motion.toY, motion.toZ);
                transform.setPosition(at);
                end(commandBuffer, self, construct, definition, EndReason.ARRIVED, tick, tps);
                return false;
            }
            // Faces its own flight, so "Move: Travel, Aim: Self" on a moving construct reads its heading.
            faceHeading(commandBuffer, self, motion, definition.body());

            if (motion.stopOnBlock && Blocks.isSolid(commandBuffer.getExternalData().getWorld(),
                (int) Math.floor(at.x), (int) Math.floor(at.y), (int) Math.floor(at.z)))
            {
                // Left where it struck, so an OnEnd impact originates against the surface.
                end(commandBuffer, self, construct, definition, EndReason.BLOCKED, tick, tps);
                return false;
            }

            transform.setPosition(at);
            return true;
        }

        /**
         * Points a following construct the way its anchor points. Copied rather than derived from the
         * ride vector, which has no yaw when looking straight up.
         */
        private static void faceAnchor(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self,
                                       @Nullable Ref<EntityStore> anchor, ConstructEntityBody body)
        {
            if (anchor == null || !anchor.isValid()) return;

            HeadRotation from = commandBuffer.getComponent(anchor, HeadRotation.getComponentType());
            HeadRotation to = commandBuffer.getComponent(self, HeadRotation.getComponentType());
            if (from == null || to == null) return;

            to.setRotation(from.getRotation());
            faceBody(commandBuffer, self, from.getRotation(), body);
        }

        /** Points a travelling construct along its own velocity. */
        private static void faceHeading(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self,
                                        ConstructMotion motion, ConstructEntityBody body)
        {
            HeadRotation head = commandBuffer.getComponent(self, HeadRotation.getComponentType());
            if (head == null) return;

            Vector3d heading = new Vector3d(motion.vx, motion.vy, motion.vz);
            if (heading.lengthSquared() < 1.0e-9) return;

            Aim.rotationOf(heading, head.getRotation());
            faceBody(commandBuffer, self, head.getRotation(), body);
        }

        /**
         * Turns the body to match, yaw only unless the body noses: the transform rotation is what the
         * model draws with, and a baked pitch would lay a model on its side.
         */
        private static void faceBody(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self,
                                     Rotation3f head, ConstructEntityBody body)
        {
            TransformComponent transform = commandBuffer.getComponent(self, TransformComponent.getComponentType());
            if (transform == null) return;

            Rotation3f drawn = transform.getRotation();
            drawn.setYaw(head.yaw());
            // Written every tick so a nosing shaft keeps following its arc.
            if (body.noses()) drawn.setPitch(head.pitch());
            body.mount(drawn);
        }

        /**
         * The unit direction an anchor is looking, or null. Separate from {@link #ridePoint} because
         * a release measures sweep off the look alone (the ride point includes walking).
         */
        @Nullable
        private static Vector3d lookOf(CommandBuffer<EntityStore> commandBuffer, @Nullable Ref<EntityStore> anchor)
        {
            if (anchor == null || !anchor.isValid()) return null;

            HeadRotation head = commandBuffer.getComponent(anchor, HeadRotation.getComponentType());
            if (head == null) return null;

            Vector3d look = new Vector3d(head.getDirection());
            if (look.lengthSquared() < 1.0e-9) return null;
            return look.normalize();
        }

        /** Where a follow wants to be: in front of its anchor's eyes, at its distance. */
        @Nullable
        private static Vector3d ridePoint(CommandBuffer<EntityStore> commandBuffer,
                                          @Nullable Ref<EntityStore> anchor, float distance,
                                          float up, float right)
        {
            if (anchor == null || !anchor.isValid()) return null;

            TransformComponent transform = commandBuffer.getComponent(anchor, TransformComponent.getComponentType());
            Vector3d look = lookOf(commandBuffer, anchor);
            if (transform == null || look == null) return null;

            ModelComponent model = commandBuffer.getComponent(anchor, ModelComponent.getComponentType());
            double eye = model != null ? model.getModel().getEyeHeight(anchor, commandBuffer) : 1.6;

            // Through Placement.shift, so a station is levelled exactly like a spawn's Offset.
            return Placement.shift(new Vector3d(transform.getPosition()).add(0.0, eye, 0.0),
                look, distance, up, right);
        }

        /**
         * Moves a follower one tick toward its station. A pending snap wins and is spent; otherwise ease
         * by {@code smoothing}, capped by {@code rate} when authored.
         */
        private static void close(Vector3d at, Vector3d ride, ConstructMotion motion, float step)
        {
            if (motion.snapping)
            {
                motion.snapping = false;
                at.set(ride);
                return;
            }

            double gap = at.distance(ride);
            if (gap < 1.0e-6) return;

            double fraction = motion.smoothing;
            if (motion.rate > 0.0f) fraction = Math.min(fraction, motion.rate * step / gap);
            at.lerp(ride, Math.min(1.0, fraction));
        }

        /**
         * Where on its ring an orbiting construct belongs this tick. Off the anchor's position only (not
         * the head), so the ring does not swing when its owner looks around. Angle from the world clock,
         * so beads stay in step; a {@code Period} of zero parks the ring at its phase.
         */
        @Nullable
        private static Vector3d ringPoint(CommandBuffer<EntityStore> commandBuffer,
                                          @Nullable Ref<EntityStore> anchor, ConstructMotion motion,
                                          long tick, int tps)
        {
            if (anchor == null || !anchor.isValid()) return null;

            TransformComponent transform = commandBuffer.getComponent(anchor, TransformComponent.getComponentType());
            if (transform == null) return null;

            double turns = motion.orbitPhase;
            if (motion.orbitPeriod > 0.0f) turns += (tick / (double) Math.max(1, tps)) / motion.orbitPeriod;

            double angle = turns * 2.0 * Math.PI;
            return new Vector3d(transform.getPosition()).add(
                Math.cos(angle) * motion.distance, motion.orbitHeight, Math.sin(angle) * motion.distance);
        }

        /**
         * Runs the shared pulse and then the state's own. Additive, so an upkeep in the shared pulse
         * need not be repeated per state.
         */
        private static void pulse(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self,
                                  ConstructEntity construct, ConstructEntityDefinition definition, long tick, int tps)
        {
            ConstructPulse[] rows = definition.pulses();
            if (construct.nextRowTick.length != rows.length)
            {
                arm(commandBuffer, self, construct, rows, tick, tps);
                return;
            }

            boolean sharedDue = construct.pulseTicks > 0 && tick >= construct.nextPulseTick
                && !(definition.onPulse().isEmpty() && definition.statePulse(construct.state).isEmpty());

            // Due rows are decided and their deadlines advanced before any runs, so a row changing state
            // or ending the construct cannot reach into this tick's schedule. "armed" is looked up once,
            // only when a marked row is due.
            byte armed = 0;
            long due = 0L;
            for (int i = 0; i < rows.length && i < 64; i++)
            {
                if (construct.rowTicks[i] <= 0 || tick < construct.nextRowTick[i]) continue;

                // A marked (sure-hit) row arms only when the dome closes, else a domain cleaves during
                // its expansion before the caster's own immunity (raised in OnBuilt) is up. Derived, not
                // a key. The deadline is not advanced while waiting, so the first beat lands on the
                // closing (built() runs before this).
                if (rows[i].sureHit())
                {
                    if (armed == 0) armed = armed(commandBuffer, self) ? (byte) 1 : (byte) -1;
                    if (armed < 0) continue;
                }

                construct.nextRowTick[i] = tick + construct.rowTicks[i];
                if (rows[i].runsIn(construct.state)) due |= 1L << i;
            }

            if (!sharedDue && due == 0L) return;

            // One context for everything due, on the construct's own kept cast, so carve buffers survive
            // between beats.
            AbilityContext ctx = AbilitySystems.contextOn(commandBuffer, self, Program.EMPTY,
                construct.level, tick, tps, cast(construct));

            if (sharedDue)
            {
                construct.nextPulseTick = tick + construct.pulseTicks;
                ctx.setPulseSeconds(construct.pulseTicks / (float) Math.max(1, tps));
                if (definition.onPulse().run(ctx)) definition.statePulse(construct.state).run(ctx);

                if (spent(ctx))
                {
                    end(commandBuffer, self, construct, definition, EndReason.DEPLETED, tick, tps);
                    return;
                }
                resume(ctx);
            }

            for (int i = 0; i < rows.length && i < 64; i++)
            {
                if ((due & 1L << i) == 0L) continue;

                // Each row reports its own rate for per-second amounts.
                ctx.setPulseSeconds(construct.rowTicks[i] / (float) Math.max(1, tps));
                rows[i].actions().run(ctx);

                // A row that could not pay ends the construct (Depleted).
                if (spent(ctx))
                {
                    end(commandBuffer, self, construct, definition, EndReason.DEPLETED, tick, tps);
                    return;
                }

                // Any other stop is this beat standing down (a Require, a Stop); clear it so the next
                // row runs on its own terms.
                resume(ctx);
            }
        }

        /**
         * Whether this construct's guaranteed offence has armed (its walls are up). No structure means
         * armed. Reads {@link Structure#built}, which saves, so a restored standing dome is armed.
         */
        private static boolean armed(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self)
        {
            Structure structure = commandBuffer.getComponent(self, Structure.getComponentType());
            return structure == null || structure.built;
        }

        /** Whether a stopped pulse stopped because something could not be paid: the one stop that ends a construct. */
        private static boolean spent(AbilityContext ctx) {
            return ctx.isStopped() && ctx.endReason == AbilityContext.END_UNPAID;
        }

        /**
         * Resets the shared context for the next row. {@code endReason} and {@code blocked} are cleared
         * too, since {@link AbilityContext#stop} keeps only the first reason.
         */
        private static void resume(AbilityContext ctx)
        {
            // Only a stop is cleared; pulses run on Program.EMPTY and never park.
            if (ctx.flow != AbilityContext.STOP) return;

            ctx.flow = AbilityContext.RUN;
            ctx.endReason = AbilityContext.END_COMPLETE;
            ctx.blocked = null;
        }

        /** The construct's own cast, built on first use (never for constructs that never beat). */
        private static AbilityCast cast(ConstructEntity construct)
        {
            if (construct.pulseCast == null) construct.pulseCast = new AbilityCast();
            return construct.pulseCast;
        }

        /**
         * Resolves each row's interval and gives it its first deadline. Runs on the first tick and the
         * first tick after a load (deadlines are absolute ticks), and needs a context to read intervals.
         * Nothing beats on the arming tick.
         */
        private static void arm(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self,
                                ConstructEntity construct, ConstructPulse[] rows, long tick, int tps)
        {
            construct.nextRowTick = new long[rows.length];
            construct.rowTicks = new int[rows.length];
            if (rows.length == 0) return;

            AbilityContext ctx = AbilitySystems.contextOn(commandBuffer, self, Program.EMPTY,
                construct.level, tick, tps, cast(construct));

            for (int i = 0; i < rows.length; i++)
            {
                Value interval = rows[i].interval();
                int ticks = interval == null ? 0 : Math.max(1, ctx.ticks(interval.get(ctx)));
                construct.rowTicks[i] = ticks;
                construct.nextRowTick[i] = ticks > 0 ? tick + ticks : Long.MAX_VALUE;
            }
        }
    }

    /**
     * Pays the construct out ({@code OnEnd}) and removes it, or starts its structure's collapse. Guarded
     * by {@code ended}, so nested effects cannot pay out twice. Public so an owner can end one
     * ({@code Dismiss}, {@link EndReason#RELEASED}) through the same teardown.
     */
    public static void end(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self,
                           ConstructEntity construct, ConstructEntityDefinition definition, byte reason,
                           long tick, int tps)
    {
        // Also reached from outside the tick, e.g. a second press during a dome's collapse.
        if (construct.ended) return;

        construct.ended = true;

        EndHandler[] handlers = definition.onEnd();
        if (handlers.length > 0)
        {
            AbilityContext ctx = AbilitySystems.contextOn(commandBuffer, self, Program.EMPTY,
                construct.level, tick, tps);
            EndHandler.run(ctx, handlers, reason, Keys.END_SCALE, Keys.END_REASON);
        }

        // A restoring structure collapses over time: the entity stays until StructureSystems removes it.
        Structure structure = commandBuffer.getComponent(self, Structure.getComponentType());
        if (structure != null && structure.definition() != null && structure.definition().restores())
        {
            StructureSystems.beginClear(structure, structure.definition(), tps);
            if (StructureSystems.isClearing(structure)) return;
        }

        commandBuffer.tryRemoveEntity(self, RemoveReason.REMOVE);
    }

    /**
     * Hands carried data back when a construct is removed, off the engine's removal hook so no despawn
     * path can skip it. Unload is not removal: data stays on the component until a real removal.
     */
    public static final class Sweep extends RefSystem<EntityStore>
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(CONSTRUCT_ENTITY_TYPE);
        }

        @Override
        public void onEntityAdded(@Nonnull Ref<EntityStore> ref, @Nonnull AddReason reason,
                                  @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {}

        @Override
        public void onEntityRemove(@Nonnull Ref<EntityStore> ref, @Nonnull RemoveReason reason,
                                   @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            ConstructEntity construct = store.getComponent(ref, CONSTRUCT_ENTITY_TYPE);
            if (construct == null || !construct.hasCarriedData()) return;
            Carry.handBack(store, commandBuffer, ref, construct);
        }
    }
}
