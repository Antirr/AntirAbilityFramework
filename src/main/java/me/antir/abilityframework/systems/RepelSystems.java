package me.antir.abilityframework.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.math.shape.Box;
import com.hypixel.hytale.protocol.ChangeVelocityType;
import com.hypixel.hytale.server.core.modules.entity.component.BoundingBox;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent;
import com.hypixel.hytale.server.core.modules.entity.system.TransformSystems;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.systems.SteeringSystem;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.data.query.sources.Aim;
import me.antir.abilityframework.builtin.ability.data.world.Blocks;
import me.antir.abilityframework.components.MovementOverrides;
import me.antir.abilityframework.components.RepelField;
import me.antir.abilityframework.data.movement.MovementFields;
import me.antir.abilityframework.util.VelocityUtil;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * What drives a {@link RepelField}: every tick, every body near the carrier is held to the most it
 * may close at its distance, and anything inside the wall is put back out.
 *
 * <p>Every tick and not on a pulse for the reason {@link PullSystems} gives: a wall sampled at a
 * quarter second lets a walking body a block and a half inside before it is noticed, which is a
 * shove, not a wall.
 *
 * <h2>Two kinds of body, two seams, because velocity is the wrong tool for both bands</h2>
 * The first cut pushed everything with velocity, against a measurement of how fast it was closing.
 * That is a controller fighting the body's own legs one tick behind them: the body steps in, is
 * shoved out, steps in again. It read as a mob being teleported toward the caster in little steps,
 * and the shoves that were no longer needed kept sliding players away afterwards.
 *
 * <ul>
 *   <li><b>Anything the server moves</b> (NPCs and the rest) is held by POSITION. Each tick it may be
 *       no closer than where it ended last tick minus what the band allows, and never inside the
 *       wall. Its own motion is left alone, so a mob keeps walking at you and simply does not
 *       arrive. There is nothing to overshoot and nothing to slide.</li>
 *   <li><b>A player</b> reports their own position, so it cannot be held that way. The slow band is
 *       their real movement speed instead (a {@link MovementOverrides} row while they are closing),
 *       and only the wall uses velocity: what the field adds is remembered and taken back once it is
 *       no longer needed, so a push ends where it was meant to rather than coasting.</li>
 * </ul>
 */
public final class RepelSystems
{
    /** Ticks a body may go unseen before its track is forgotten. */
    private static final long FORGET = 20L;

    /** Weight of a fresh measurement against the smoothed one. Player positions arrive unevenly. */
    private static final double SMOOTH = 0.5;

    /** Measured radial speed, blocks/s, past which a player counts as closing or leaving. */
    private static final double MOVING = 0.2;

    /** Lifetime of a player's slow row: re-published every tick, lapses on its own if the field goes. */
    private static final float SLOW_SECONDS = 0.5f;

    /** Seconds an NPC's carry speed takes to follow what the field asks of it (time constant). */
    private static final double CARRY_TAU = 0.08;

    /** Most an NPC may trail where the field wants it, in blocks, before the carry catches up outright. */
    private static final double CARRY_LAG = 0.35;

    private RepelSystems() {}

    /**
     * Runs after the NPCs have stepped and before the tracker reads them.
     *
     * <h2>Why the order matters</h2>
     * An NPC is held by setting its position. Run before {@link SteeringSystem} and the mob's own
     * stride lands on top of the correction and is what gets sent, so the client sees it lean in
     * every tick and snap back the next; run after the tracker and the correction is sent a tick
     * late. Between the two, what goes out is where the field put it. The steering edge is only
     * declared when the NPC module registered that system, since a dependency on an unregistered
     * class is refused outright.
     */
    public static final class Field extends EntityTickingSystem<EntityStore>
    {
        private final Query<EntityStore> query = RepelField.getComponentType();
        private final Set<Dependency<EntityStore>> dependencies = EntityStore.REGISTRY.hasSystemClass(SteeringSystem.class)
            ? Set.of(new SystemDependency<>(Order.AFTER, SteeringSystem.class),
                     new SystemDependency<>(Order.BEFORE, TransformSystems.EntityTrackerUpdate.class))
            : Set.of(new SystemDependency<>(Order.BEFORE, TransformSystems.EntityTrackerUpdate.class));

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return query;
        }

        @Nonnull
        @Override
        public Set<Dependency<EntityStore>> getDependencies() {
            return dependencies;
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            RepelField field = chunk.getComponent(entityIdx, RepelField.getComponentType());
            if (field == null) return;

            Ref<EntityStore> self = chunk.getReferenceTo(entityIdx);
            if (self == null) return;

            long tick = store.getExternalData().getWorld().getTick();
            if (tick >= field.expiresTick)
            {
                commandBuffer.tryRemoveComponent(self, RepelField.getComponentType());
                return;
            }

            TransformComponent at = commandBuffer.getComponent(self, TransformComponent.getComponentType());
            if (at == null || deltaTime <= 0.0f) return;

            ease(field, deltaTime);

            Vector3d centre = new Vector3d(at.getPosition()).add(0.0, field.up, 0.0);
            measureSelf(field, centre, deltaTime, tick);

            Pass pass = new Pass(commandBuffer, self, field, centre, deltaTime, tick,
                store.getExternalData().getWorld().getTps());
            pass.run();

            field.tracks.int2ObjectEntrySet().removeIf(e -> tick - e.getValue().seen > FORGET);
        }

        /** Walks the live widen toward what was asked for. See {@link RepelField#widenTarget}. */
        private static void ease(RepelField field, float dt)
        {
            float gap = field.widenTarget - field.widen;
            if (gap == 0.0f) return;

            float step = Math.max(0.01f, field.grow) * dt;
            field.widen = Math.abs(gap) <= step ? field.widenTarget : field.widen + Math.copySign(step, gap);
        }

        /** The carrier's smoothed horizontal velocity, from its position last tick. */
        private static void measureSelf(RepelField field, Vector3d centre, double dt, long tick)
        {
            if (field.selfSeen == tick - 1)
            {
                field.selfVX += ((centre.x - field.selfX) / dt - field.selfVX) * SMOOTH;
                field.selfVZ += ((centre.z - field.selfZ) / dt - field.selfVZ) * SMOOTH;
            }
            else
            {
                field.selfVX = 0.0;
                field.selfVZ = 0.0;
            }

            field.selfX = centre.x;
            field.selfZ = centre.z;
            field.selfSeen = tick;
        }
    }

    /** One tick of one field. */
    private static final class Pass
    {
        private final CommandBuffer<EntityStore> commands;
        private final Ref<EntityStore> self;
        private final RepelField field;
        private final Vector3d centre;
        private final double dt;
        private final long tick;
        private final int tps;
        private final double wall;
        private final double outer;
        private final double carryBlend;

        Pass(CommandBuffer<EntityStore> commands, Ref<EntityStore> self, RepelField field, Vector3d centre,
             double dt, long tick, int tps)
        {
            this.commands = commands;
            this.self = self;
            this.field = field;
            this.centre = centre;
            this.dt = dt;
            this.tick = tick;
            this.tps = Math.max(1, tps);
            this.wall = field.wallRadius();
            this.outer = field.outerRadius();
            this.carryBlend = 1.0 - Math.exp(-dt / CARRY_TAU);
        }

        void run()
        {
            // A body is found by its origin and judged by its edge, so look a little past the rim.
            List<Ref<EntityStore>> near = new ArrayList<>();
            Aim.nearby(this.commands, this.centre, this.outer + 2.0, near);

            int held = 0;
            for (int i = 0; i < near.size() && held < this.field.limit; i++)
            {
                Ref<EntityStore> victim = near.get(i);

                // By index: Ref does not override equals.
                if (victim.getIndex() == this.self.getIndex()) continue;
                if (!this.field.constructs
                    && (this.commands.getComponent(victim, ConstructEntity.getComponentType()) != null
                        || me.antir.abilityframework.builtin.ability7.Ability7.isOwned(this.commands, victim))) continue;
                if (this.commands.getComponent(victim, DeathComponent.getComponentType()) != null) continue;

                TransformComponent where = this.commands.getComponent(victim, TransformComponent.getComponentType());
                if (where == null) continue;

                if (hold(victim, where)) held++;
            }
        }

        /** One body, one tick. Returns whether it was inside the field. */
        private boolean hold(Ref<EntityStore> victim, TransformComponent where)
        {
            Vector3d pos = where.getPosition();

            double width = 0.6;
            double height = 1.8;
            BoundingBox box = this.commands.getComponent(victim, BoundingBox.getComponentType());
            if (box != null)
            {
                Box shape = box.getBoundingBox();
                width = Math.max(shape.width(), shape.depth());
                height = shape.height();
            }

            double dx = pos.x - this.centre.x;
            double dz = pos.z - this.centre.z;
            double flat = Math.sqrt(dx * dx + dz * dz);

            // To the nearest point of the body's vertical span, so somebody standing a block below
            // the centre is as close as their head is, and a body clear overhead is out of reach.
            double nearestY = Math.max(pos.y, Math.min(this.centre.y, pos.y + height));
            double dy = nearestY - this.centre.y;
            double extent = VelocityUtil.pullExtent(width, width);
            double edge = Math.sqrt(flat * flat + dy * dy) - extent;

            boolean player = VelocityUtil.isPlayer(this.commands, victim);
            RepelField.Track track = this.field.tracks.get(victim.getIndex());

            // Straight overhead or underneath there is no outward horizontal, and inventing one would
            // throw the body sideways at random. Only the horizontal is ever moved: a field that
            // shoved upward would launch whatever stood next to it.
            if (flat < 1.0e-3 || edge > this.outer)
            {
                if (track != null)
                {
                    if (player) unslow(victim, track);
                    track.edge = Double.NaN;
                    track.injected = 0.0;
                    track.carry = 0.0;
                    remember(track, pos, 0.0);
                }
                return false;
            }

            double nx = dx / flat;
            double nz = dz / flat;

            // Measured from where the body was last tick, so it covers an NPC's own walking (which
            // no velocity seam reports) and the field's own pushes alike.
            if (track == null)
            {
                track = new RepelField.Track();
                Vector3d have = VelocityUtil.current(this.commands, victim);
                track.radial = have.x * nx + have.z * nz;
                this.field.tracks.put(victim.getIndex(), track);
            }
            else if (track.seen == this.tick - 1)
            {
                double measured = ((pos.x - track.x) * nx + (pos.z - track.z) * nz) / this.dt;
                track.radial += (measured - track.radial) * SMOOTH;
            }
            remember(track, pos, track.radial);

            if (player) holdPlayer(victim, track, pos, edge, nx, nz, width, height);
            else holdBody(where, track, edge, flat, dy, extent, nx, nz, width, height);
            return true;
        }

        // ======================== SERVER-MOVED BODIES ========================
        /**
         * Holds a body the server moves by putting it where the field allows.
         *
         * <p>{@code edge} is measured against where the carrier is NOW and {@code track.edge} against
         * where it was, so the carrier's own approach is in the difference: walk at a mob and it is
         * carried ahead of you at your pace, minus what the band lets it give up.
         */
        private void holdBody(TransformComponent where, RepelField.Track track, double edge, double flat,
                              double dy, double extent, double nx, double nz, double width, double height)
        {
            double target = edge;

            // The most it may have closed since last tick, at the speed the band allows where it was.
            if (!Double.isNaN(track.edge) && edge < track.edge)
            {
                double allowed = this.field.approach * shape(Math.max(track.edge, this.wall));
                target = Math.max(edge, track.edge - allowed * this.dt);
            }

            // Inside the wall (the carrier walked in, or the field grew): out again, on the wall's clock.
            if (target < this.wall)
            {
                double speed = (this.wall - target) / Math.max(0.05, this.field.time);
                if (this.field.minSpeed > 0.0f) speed = Math.max(speed, this.field.minSpeed);
                if (this.field.maxSpeed > 0.0f) speed = Math.min(speed, this.field.maxSpeed);
                target = Math.min(this.wall, target + speed * this.dt);
            }

            track.edge = edge;
            if (target - edge < 1.0e-4)
            {
                track.carry += -track.carry * this.carryBlend;
                return;
            }

            // Pinned: a solid block right behind it. Left where it is rather than put into the block.
            if (backedUp(where.getPosition(), nx, nz, width, height))
            {
                track.carry = 0.0;
                return;
            }

            // Back from the edge distance to a horizontal one, keeping the height it has.
            double reach = target + extent;
            if (reach * reach <= dy * dy) return;
            double wanted = Math.sqrt(reach * reach - dy * dy);
            double step = wanted - flat;
            if (step <= 0.0) return;

            // CARRIED AT A SMOOTHED SPEED, NOT SNAPPED. The target follows the carrier, and a player's
            // position reaches the server unevenly: nothing one tick, two ticks' worth the next. Snapped
            // to it, a mob held at the wall copies that rhythm exactly and is seen to hitch along in
            // front of whoever walks into it. Moved at a speed that follows the step instead, it glides;
            // what it falls behind is still owed (track.edge keeps the target, not where it got to),
            // and it never trails by more than CARRY_LAG, so a sprint cannot carry the wall through it.
            track.carry += (step / this.dt - track.carry) * this.carryBlend;
            double move = Math.min(step, Math.max(track.carry * this.dt, step - CARRY_LAG));

            // Read before the write: setPosition copies into the same vector getPosition hands out.
            Vector3d pos = where.getPosition();
            double x = pos.x + nx * move;
            double z = pos.z + nz * move;
            where.setPosition(new Vector3d(x, pos.y, z));

            track.edge = target;
            track.x = x;
            track.z = z;
        }

        // ======================== PLAYERS ========================
        /**
         * Slows a closing player through their own movement speed, and pushes only at the wall.
         *
         * <p>The slow is only on while they are measured CLOSING, so backing off or walking around
         * the field is at full speed. It never reaches zero ({@link RepelField#slowFloor}): a player
         * held completely still could never be measured walking away, and would be stuck.
         */
        private void holdPlayer(Ref<EntityStore> victim, RepelField.Track track, Vector3d pos, double edge,
                                double nx, double nz, double width, double height)
        {
            float floor = Math.max(0.0f, Math.min(1.0f, this.field.slowFloor));
            float factor = (float) (floor + (1.0 - floor) * shape(edge));

            boolean closing = track.radial < -MOVING;
            boolean leaving = track.radial > MOVING;
            boolean engaged = closing || (track.slow < 1.0f && !leaving);
            slow(victim, track, engaged ? factor : 1.0f);

            // The wall, relative to the carrier: anything inside goes out on the wall's clock, and a
            // carrier walking in adds its own approach to what the body has to do.
            double relative = edge < this.wall
                ? wallSpeed(this.wall - edge)
                : -this.field.approach * shape(edge);
            double closingSelf = this.field.selfVX * nx + this.field.selfVZ * nz;
            double wanted = relative + closingSelf;

            // What was added and has since died away is not owed back.
            track.injected = Math.min(track.injected, Math.max(0.0, track.radial));

            double excess = wanted - track.radial;
            if (excess > 1.0e-3)
            {
                // Pinned: a solid block right behind them. Pushing anyway grows every tick against a
                // measurement that never answers, and collision turns it into a slide along the face.
                if (backedUp(pos, nx, nz, width, height))
                {
                    track.radial = 0.0;
                    return;
                }

                double push = Math.min(excess * this.field.gain, VelocityUtil.MAX_PULL_SPEED);
                if (!push(victim, nx, nz, push)) return;

                // Counted as landed until the next measurement says otherwise, so a client that
                // answers a tick late is not pushed twice for the same step.
                track.radial += push;
                track.injected += push;
                return;
            }

            // Take back what the field put in once it is no longer needed, so a push ends at the rim
            // instead of coasting on past it. Never more than was added: their own walking is theirs.
            double surplus = track.radial - Math.max(wanted, 0.0);
            if (track.injected <= 0.0 || surplus <= 1.0e-3) return;

            double brake = Math.min(track.injected, surplus) * this.field.gain;
            if (!push(victim, nx, nz, -brake)) return;

            track.radial -= brake;
            track.injected -= brake;
        }

        private boolean push(Ref<EntityStore> victim, double nx, double nz, double speed)
        {
            // An Add along the outward line only: sideways motion and falling are the player's own.
            return VelocityUtil.apply(this.commands, victim, new Vector3d(nx * speed, 0.0, nz * speed),
                ChangeVelocityType.Add, null, this.field.npcScale, this.tick);
        }

        /** Publishes (or lifts) a player's slow, in 5% steps so a creeping body is not a packet a tick. */
        private void slow(Ref<EntityStore> victim, RepelField.Track track, float factor)
        {
            float stepped = Math.round(factor * 20.0f) / 20.0f;
            if (stepped >= 0.999f)
            {
                unslow(victim, track);
                return;
            }

            // Re-published every tick to keep the row alive; it only sends a packet when the number moved.
            int[] fields = slowFields();
            byte[] modes = new byte[fields.length];
            float[] amounts = new float[fields.length];
            Arrays.fill(modes, MovementOverrides.MULTIPLY);
            Arrays.fill(amounts, stepped);
            MovementOverrides.put(this.commands, victim, this.tick, this.tps, source(), fields, modes, amounts,
                SLOW_SECONDS);
            track.slow = stepped;
        }

        private void unslow(Ref<EntityStore> victim, RepelField.Track track)
        {
            if (track.slow >= 1.0f) return;
            MovementOverrides.clear(this.commands, victim, this.tick, source());
            track.slow = 1.0f;
        }

        /** One row per field, so two casters' fields do not overwrite each other's slow. */
        private String source() {
            return "Repel@" + this.self.getIndex();
        }

        // ======================== SHARED ========================
        /** 0 at the wall rising to 1 at the rim, through the field's curve. */
        private double shape(double edge)
        {
            double band = Math.max(1.0e-3, this.outer - this.wall);
            double frac = Math.max(0.0, Math.min(1.0, (edge - this.wall) / band));
            return this.field.curve == 1.0f ? frac : Math.pow(frac, Math.max(0.05, this.field.curve));
        }

        /** How fast a body this deep inside the wall goes back out. */
        private double wallSpeed(double depth)
        {
            double speed = depth / Math.max(0.05, this.field.time);
            if (this.field.minSpeed > 0.0f) speed = Math.max(speed, this.field.minSpeed);
            if (this.field.maxSpeed > 0.0f) speed = Math.min(speed, this.field.maxSpeed);
            return speed;
        }

        /** Whether a solid block sits just outward of the body, at knee or chest height. */
        private boolean backedUp(Vector3d pos, double nx, double nz, double width, double height)
        {
            World world = this.commands.getExternalData().getWorld();
            double reach = width * 0.5 + 0.3;
            int x = (int) Math.floor(pos.x + nx * reach);
            int z = (int) Math.floor(pos.z + nz * reach);

            // Knee rather than feet, so a body at a one-block step can still be moved up and over it;
            // chest so a low gap overhead does not count.
            int knee = (int) Math.floor(pos.y + 0.6);
            int chest = (int) Math.floor(pos.y + Math.max(0.6, Math.min(height - 0.3, 1.4)));
            return Blocks.isSolid(world, x, knee, z) || Blocks.isSolid(world, x, chest, z);
        }

        private void remember(RepelField.Track track, Vector3d pos, double radial)
        {
            track.x = pos.x;
            track.z = pos.z;
            track.radial = radial;
            track.seen = this.tick;
        }
    }

    /** {@code Speed} and {@code Air}: walking, running and air control, not jumping. */
    private static int[] slowFields()
    {
        if (slowFields == null)
        {
            int[] speed = MovementFields.resolve("Speed");
            int[] air = MovementFields.resolve("Air");
            int a = speed == null ? 0 : speed.length;
            int b = air == null ? 0 : air.length;
            int[] both = new int[a + b];
            if (speed != null) System.arraycopy(speed, 0, both, 0, a);
            if (air != null) System.arraycopy(air, 0, both, a, b);
            slowFields = both;
        }
        return slowFields;
    }

    private static int[] slowFields;
}
