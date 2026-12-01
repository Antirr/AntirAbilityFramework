package me.antir.abilityframework.builtin.ability7.builtin.projectilecatch;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.SystemGroup;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.spatial.SpatialResource;
import com.hypixel.hytale.component.system.RefSystem;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.math.shape.Box;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.entity.InteractionChain;
import com.hypixel.hytale.server.core.entity.InteractionManager;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.entity.entities.ProjectileComponent;
import com.hypixel.hytale.server.core.entity.knockback.KnockbackComponent;
import com.hypixel.hytale.server.core.modules.collision.CollisionModule;
import com.hypixel.hytale.server.core.modules.collision.TangiableEntitySpatialSystem;
import com.hypixel.hytale.server.core.modules.entity.LegacyProjectileSystems;
import com.hypixel.hytale.server.core.modules.entity.component.BoundingBox;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageModule;
import com.hypixel.hytale.server.core.modules.interaction.InteractionModule;
import com.hypixel.hytale.server.core.modules.physics.component.Velocity;
import com.hypixel.hytale.server.core.modules.physics.util.PhysicsMath;
import com.hypixel.hytale.server.core.modules.projectile.config.StandardPhysicsProvider;
import com.hypixel.hytale.server.core.modules.projectile.system.StandardPhysicsTickSystem;
import com.hypixel.hytale.server.core.modules.time.TimeResource;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Where projectiles are caught, held and let go.
 *
 * <ul>
 * <li>{@link Shell}: the real catch. Each tick, before the engine moves them, projectiles about to cross
 *     a wearer's shell (the hitbox grown by {@link ProjectileCatch#stopDistance}) are frozen on it.</li>
 * <li>{@link Arm} / {@link ArmLegacy}: every projectile gets a catch hook in front of its impact handler
 *     as it spawns, the backstop for one that reaches the hitbox anyway: frozen at the contact, before any
 *     damage or hit effect exists.</li>
 * <li>{@link Filter}: projectile damage that reaches a field wearer anyway (a client-predicted shot the
 *     client reports itself, a hook that could not install) is cancelled with its knockback and the rest
 *     of its hit chain, and the projectile frozen if nothing froze it yet.</li>
 * <li>{@link Hold}: every tick, frozen projectiles near a catcher walking at them are pushed and turned
 *     out of the way, and are released as live projectiles once outside the field, past their linger,
 *     or when the field drops.</li>
 * </ul>
 */
public final class CatchSystems
{
    private CatchSystems() {}

    // ======================== ARM ========================
    /** Hooks standard projectiles ({@code ProjectileConfig}: player bows and most new content). */
    public static final class Arm extends RefSystem<EntityStore>
    {
        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return StandardPhysicsProvider.getComponentType();
        }

        @Override
        public void onEntityAdded(@Nonnull Ref<EntityStore> ref, @Nonnull AddReason reason, @Nonnull Store<EntityStore> store,
                                  @Nonnull CommandBuffer<EntityStore> commands)
        {
            StandardPhysicsProvider physics = store.getComponent(ref, StandardPhysicsProvider.getComponentType());
            if (physics == null || physics.getImpactConsumer() instanceof CatchImpact) return;
            physics.setImpactConsumer(new CatchImpact(physics.getImpactConsumer()));
        }

        @Override
        public void onEntityRemove(@Nonnull Ref<EntityStore> ref, @Nonnull RemoveReason reason, @Nonnull Store<EntityStore> store,
                                   @Nonnull CommandBuffer<EntityStore> commands) {}
    }

    /** Hooks legacy projectiles ({@code LaunchProjectile}: skeleton archers and most NPC shots). */
    public static final class ArmLegacy extends RefSystem<EntityStore>
    {
        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return ProjectileComponent.getComponentType();
        }

        @Override
        public void onEntityAdded(@Nonnull Ref<EntityStore> ref, @Nonnull AddReason reason, @Nonnull Store<EntityStore> store,
                                  @Nonnull CommandBuffer<EntityStore> commands) {
            LegacyCatchImpact.wrap(store.getComponent(ref, ProjectileComponent.getComponentType()));
        }

        @Override
        public void onEntityRemove(@Nonnull Ref<EntityStore> ref, @Nonnull RemoveReason reason, @Nonnull Store<EntityStore> store,
                                   @Nonnull CommandBuffer<EntityStore> commands) {}
    }

    // ======================== SHELL ========================
    /**
     * Catches projectiles on a wearer's shell instead of their hitbox. Runs after the tangible-entity
     * index is built and before either projectile physics moves anything, and sweeps the move the
     * projectile is about to make this tick (its velocity over one tick) against each nearby wearer's
     * box grown by the stop distance for its speed and by the projectile's own half size. The earliest
     * crossing wins and the projectile is frozen right there. A projectile already inside a shell (shot
     * from point blank) is caught where it is, if it is heading in. A wearer's own shots go out freely.
     */
    public static final class Shell extends EntityTickingSystem<EntityStore>
    {
        /** Slower than this (blocks per second) is lying on the ground or stuck, not flying. */
        private static final double SLOWEST = 0.5;
        /** Search radius past the tick's path: covers the biggest wearer box plus any sane reach. */
        private static final double SEARCH = 8.0;

        private final Query<EntityStore> query = Query.and(
            Query.or(StandardPhysicsProvider.getComponentType(), ProjectileComponent.getComponentType()),
            TransformComponent.getComponentType(), Velocity.getComponentType());
        private final Set<Dependency<EntityStore>> dependencies = Set.of(
            new SystemDependency<>(Order.AFTER, TangiableEntitySpatialSystem.class),
            new SystemDependency<>(Order.BEFORE, StandardPhysicsTickSystem.class),
            new SystemDependency<>(Order.BEFORE, LegacyProjectileSystems.TickingSystem.class));
        private final List<Ref<EntityStore>> nearby = new ArrayList<>();
        private final double[] from = new double[3], move = new double[3], lo = new double[3], hi = new double[3];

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
        public void tick(float dt, int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                         @Nonnull CommandBuffer<EntityStore> commands)
        {
            Ref<EntityStore> self = chunk.getReferenceTo(index);
            Claimable hook = Freezer.hook(commands, self);
            if (hook == null || hook.claimed()) return;
            Velocity velocity = chunk.getComponent(index, Velocity.getComponentType());
            TransformComponent transform = chunk.getComponent(index, TransformComponent.getComponentType());
            if (velocity == null || transform == null) return;
            Vector3d v = velocity.getVelocity();
            double speed = v.length();
            if (speed < SLOWEST) return;

            // The same step the projectile physics takes this tick.
            double step = store.getResource(TimeResource.getResourceType()).getTimeDilationModifier()
                / (double) store.getExternalData().getWorld().getTps();
            Vector3d p = transform.getPosition();
            BoundingBox own = chunk.getComponent(index, BoundingBox.getComponentType());
            Box ob = own != null ? own.getBoundingBox() : null;
            from[0] = p.x + (ob != null ? (ob.getMin().x + ob.getMax().x) * 0.5 : 0);
            from[1] = p.y + (ob != null ? (ob.getMin().y + ob.getMax().y) * 0.5 : 0);
            from[2] = p.z + (ob != null ? (ob.getMin().z + ob.getMax().z) * 0.5 : 0);
            move[0] = v.x * step;
            move[1] = v.y * step;
            move[2] = v.z * step;
            double hx = ob != null ? ob.width() * 0.5 : 0, hy = ob != null ? ob.height() * 0.5 : 0, hz = ob != null ? ob.depth() * 0.5 : 0;
            UUID creator = creatorOf(commands, self);

            nearby.clear();
            SpatialResource<Ref<EntityStore>, EntityStore> spatial = commands.getResource(CollisionModule.get().getTangibleEntitySpatialResourceType());
            Vector3d mid = new Vector3d(from[0] + move[0] * 0.5, from[1] + move[1] * 0.5, from[2] + move[2] * 0.5);
            spatial.getSpatialStructure().collect(mid, speed * step * 0.5 + SEARCH, nearby);

            double best = Double.MAX_VALUE;
            Ref<EntityStore> catcher = null;
            ProjectileCatch caughtBy = null;
            for (Ref<EntityStore> other : nearby)
            {
                if (other.equals(self)) continue;
                ProjectileCatch field = Freezer.field(commands, other);
                if (field == null) continue;
                if (creator != null)
                {
                    UUIDComponent uuid = commands.getComponent(other, UUIDComponent.getComponentType());
                    if (uuid != null && creator.equals(uuid.getUuid())) continue;
                }
                TransformComponent ct = commands.getComponent(other, TransformComponent.getComponentType());
                BoundingBox cb = commands.getComponent(other, BoundingBox.getComponentType());
                if (ct == null || cb == null) continue;
                Box b = cb.getBoundingBox();
                Vector3d cp = ct.getPosition();
                double grow = field.stopDistance(speed, Freezer.widen(commands, other, field));
                lo[0] = cp.x + b.getMin().x - grow - hx;
                lo[1] = cp.y + b.getMin().y - grow - hy;
                lo[2] = cp.z + b.getMin().z - grow - hz;
                hi[0] = cp.x + b.getMax().x + grow + hx;
                hi[1] = cp.y + b.getMax().y + grow + hy;
                hi[2] = cp.z + b.getMax().z + grow + hz;
                double t = entry(from, move, lo, hi);
                if (Double.isNaN(t) || t >= best) continue;
                // Starting inside the shell: only caught heading in, never on its way out.
                if (t <= 0 && v.x * ((lo[0] + hi[0]) * 0.5 - from[0]) + v.y * ((lo[1] + hi[1]) * 0.5 - from[1])
                    + v.z * ((lo[2] + hi[2]) * 0.5 - from[2]) <= 0) continue;
                best = t;
                catcher = other;
                caughtBy = field;
            }
            nearby.clear();
            if (catcher == null || !hook.claim()) return;
            Freezer.freeze(commands, self, new Vector3d(p.x + move[0] * best, p.y + move[1] * best, p.z + move[2] * best), catcher, caughtBy);
        }

        @Nullable
        private static UUID creatorOf(ComponentAccessor<EntityStore> access, Ref<EntityStore> projectile)
        {
            StandardPhysicsProvider physics = access.getComponent(projectile, StandardPhysicsProvider.getComponentType());
            if (physics != null) return physics.getCreatorUuid();
            ProjectileComponent legacy = access.getComponent(projectile, ProjectileComponent.getComponentType());
            return legacy != null ? legacy.getCreatorUuid() : null;
        }

        /**
         * Where along {@code from + move * t}, t in [0, 1], the point first enters the box: 0 when it starts
         * inside, NaN when it misses this tick.
         */
        private static double entry(double[] from, double[] move, double[] lo, double[] hi)
        {
            double near = 0, far = 1;
            for (int i = 0; i < 3; i++)
            {
                if (Math.abs(move[i]) < 1.0e-9)
                {
                    if (from[i] < lo[i] || from[i] > hi[i]) return Double.NaN;
                    continue;
                }
                double a = (lo[i] - from[i]) / move[i], b = (hi[i] - from[i]) / move[i];
                near = Math.max(near, Math.min(a, b));
                far = Math.min(far, Math.max(a, b));
                if (near > far) return Double.NaN;
            }
            return near;
        }
    }

    // ======================== FILTER ========================
    public static final class Filter extends DamageEventSystem
    {
        @Nullable
        @Override
        public Query<EntityStore> getQuery() {
            return Ability7ProjectileCatchModule.CATCH.componentType();
        }

        @Override
        public SystemGroup<EntityStore> getGroup() {
            return DamageModule.get().getFilterDamageGroup();
        }

        @Override
        public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commands, @Nonnull Damage damage)
        {
            if (damage.isCancelled() || !(damage.getSource() instanceof Damage.ProjectileSource source)) return;
            Ref<EntityStore> catcher = chunk.getReferenceTo(index);
            ProjectileCatch field = Freezer.field(commands, catcher);
            if (field == null) return;
            // Cancelled damage skips the engine's particles, sounds, hit animation and numbers; knockback is
            // put on the target before the damage, so it is stripped the way the engine's own filters do.
            damage.setCancelled(true);
            commands.tryRemoveComponent(catcher, KnockbackComponent.getComponentType());

            Ref<EntityStore> projectile = source.getProjectile();
            if (projectile == null || !projectile.isValid()) return;
            cancelHitChain(commands, source.getRef(), projectile);
            Claimable hook = Freezer.hook(commands, projectile);
            // Already frozen this tick: the claim fails and only the damage needed stopping.
            if (hook != null && !hook.claim()) return;
            Freezer.freeze(commands, projectile, null, catcher, field);
        }

        /**
         * A client-reported hit runs as a {@code ProjectileHit} chain on the shooter, proxied by the
         * projectile; its impact effects come after the damage, so the chain is cancelled here (which
         * also tells the shooter's client).
         */
        private static void cancelHitChain(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> shooter, Ref<EntityStore> projectile)
        {
            if (shooter == null || !shooter.isValid() || shooter.equals(projectile)) return;
            InteractionManager manager = access.getComponent(shooter, InteractionModule.get().getInteractionManagerComponent());
            if (manager == null) return;
            InteractionChain hit = null;
            for (InteractionChain chain : manager.getChains().values())
            {
                if (chain.getType() == InteractionType.ProjectileHit && projectile.equals(chain.getContext().getEntity()))
                {
                    hit = chain;
                    break;
                }
            }
            if (hit != null) manager.cancelChains(hit);
        }
    }

    // ======================== HOLD ========================
    public static final class Hold extends EntityTickingSystem<EntityStore>
    {
        private static final double EPSILON = 1.0e-4;
        private static final double INV_SQRT2 = 0.7071067811865476;

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return Query.and(Ability7ProjectileCatchModule.frozenType(), TransformComponent.getComponentType());
        }

        @Override
        public void tick(float dt, int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                         @Nonnull CommandBuffer<EntityStore> commands)
        {
            FrozenProjectile frozen = chunk.getComponent(index, Ability7ProjectileCatchModule.frozenType());
            if (frozen == null || frozen.released || frozen.caught == null) return;
            Ref<EntityStore> self = chunk.getReferenceTo(index);
            Ref<EntityStore> catcher = frozen.caught.catcher();
            long now = store.getExternalData().getWorld().getTick();

            ProjectileCatch field = Freezer.field(commands, catcher);
            TransformComponent ct = field != null ? commands.getComponent(catcher, TransformComponent.getComponentType()) : null;
            if (field == null || ct == null || now >= frozen.deadline)
            {
                Freezer.release(commands, self, frozen);
                return;
            }

            TransformComponent t = chunk.getComponent(index, TransformComponent.getComponentType());
            BoundingBox cbb = commands.getComponent(catcher, BoundingBox.getComponentType());
            Box box = cbb != null ? cbb.getBoundingBox() : null;
            Vector3d cp = ct.getPosition();
            double cx = cp.x + (box != null ? (box.getMin().x + box.getMax().x) * 0.5 : 0);
            double cy = cp.y + (box != null ? (box.getMin().y + box.getMax().y) * 0.5 : 0.9);
            double cz = cp.z + (box != null ? (box.getMin().z + box.getMax().z) * 0.5 : 0);

            Vector3d p = t.getPosition();
            double dx = p.x - cx, dy = p.y - cy, dz = p.z - cz;
            double out = Math.max(field.radius() + Freezer.widen(commands, catcher, field), frozen.releaseAt);
            if (dx * dx + dy * dy + dz * dz > out * out)
            {
                Freezer.release(commands, self, frozen);
                return;
            }

            // Only what is level with the body is in the way of walking; what hangs above or below stays put.
            boolean level = box == null || (p.y >= cp.y + box.getMin().y && p.y <= cp.y + box.getMax().y);
            if (level && frozen.tracked)
                part(frozen, t, chunk.getComponent(index, HeadRotation.getComponentType()), cp, cx, cz, field.turn(), field.sway());
            frozen.lastCatcher.set(cp);
            frozen.tracked = true;
        }

        /**
         * Moves a frozen projectile out of a walking catcher's way, in two layers, all horizontal:
         * <ul>
         * <li>Push: within {@code sway} blocks past its {@link FrozenProjectile#keepOut}, a catcher walking at
         *     it shoves it forward and off their path (toward the side it already hangs on), by a share of
         *     their step that grows the nearer it hangs: barely at the edge, most of a step up close.</li>
         * <li>Keep-out: it never gets closer than {@link FrozenProjectile#keepOut}. One the catcher walks into
         *     slides across their motion, so a cluster parts and closes behind; a catcher standing still pushes
         *     it straight out.</li>
         * </ul>
         * Its facing and yaw turn by {@code turn} times the angle the move swung it through around the
         * catcher, so the nearer ones (moved most) turn most.
         */
        private static void part(FrozenProjectile f, TransformComponent t, @Nullable HeadRotation head, Vector3d cp, double cx, double cz,
                                 float turn, float sway)
        {
            Vector3d p = t.getPosition();
            double hx0 = p.x - cx, hz0 = p.z - cz;
            double hx = hx0, hz = hz0;
            double k = f.keepOut;
            double mx = cp.x - f.lastCatcher.x, mz = cp.z - f.lastCatcher.z;
            double ml = Math.sqrt(mx * mx + mz * mz);
            double ux = ml > EPSILON ? mx / ml : 0, uz = ml > EPSILON ? mz / ml : 0;

            double d = Math.sqrt(hx * hx + hz * hz);
            if (ml > EPSILON && d > EPSILON && sway > 0f)
            {
                // How far the catcher closed on it this step, and how much of that it gives way.
                double approach = (hx * mx + hz * mz) / d;
                double w = nearness(d - k, sway);
                if (approach > 0 && w > 0)
                {
                    int s = sideOf(f, hx, hz, ux, uz);
                    double push = approach * w * INV_SQRT2;
                    hx += (ux - uz * s) * push;
                    hz += (uz + ux * s) * push;
                    d = Math.sqrt(hx * hx + hz * hz);
                }
            }

            if (d < k - EPSILON)
            {
                if (ml > EPSILON)
                {
                    int s = sideOf(f, hx, hz, ux, uz);
                    double a = hx * ux + hz * uz;
                    double across = Math.sqrt(Math.max(0, k * k - a * a));
                    hx = a * ux - uz * s * across;
                    hz = a * uz + ux * s * across;
                }
                else if (d > EPSILON)
                {
                    hx = hx / d * k;
                    hz = hz / d * k;
                }
                else
                {
                    // Right on the centre line and nobody moving: out the way it was flying from.
                    double fl = Math.sqrt(f.facing.x * f.facing.x + f.facing.z * f.facing.z);
                    hx = fl > EPSILON ? -f.facing.x / fl * k : k;
                    hz = fl > EPSILON ? -f.facing.z / fl * k : 0;
                }
            }
            if (Math.abs(hx - hx0) < EPSILON && Math.abs(hz - hz0) < EPSILON) return;

            if (hx0 * hx0 + hz0 * hz0 > EPSILON * EPSILON && turn != 0f)
            {
                // Signed angle from the old offset to the new one, scaled by turn, applied to the facing.
                double angle = Math.atan2(hx0 * hz - hz0 * hx, hx0 * hx + hz0 * hz) * turn;
                double c = Math.cos(angle), sn = Math.sin(angle);
                double fx = f.facing.x, fz = f.facing.z;
                f.facing.x = c * fx - sn * fz;
                f.facing.z = sn * fx + c * fz;
                float heading = PhysicsMath.headingFromDirection(f.facing.x, f.facing.z);
                Rotation3f rotation = t.getRotation();
                rotation.setYaw(PhysicsMath.normalizeTurnAngle(heading + f.yawOffset));
                t.setRotation(rotation);
                if (head != null) head.getRotation().setYaw(PhysicsMath.normalizeTurnAngle(heading + f.headYawOffset));
            }
            t.setPosition(new Vector3d(cx + hx, p.y, cz + hz));
        }

        /**
         * 1 at (or inside) the keep-out, 0 at {@code sway} blocks past it. A squared smoothstep, so the weight
         * falls off fast: half way out it is a quarter, and only what hangs right in front of the catcher moves much.
         */
        private static double nearness(double past, double sway)
        {
            if (past <= 0) return 1;
            if (past >= sway) return 0;
            double w = 1 - past / sway;
            double s = w * w * (3 - 2 * w);
            return s * s;
        }

        /** +1 or -1: which side of the catcher's path ({@code ux, uz}) it parts to; dead ahead takes the side picked at the catch. */
        private static int sideOf(FrozenProjectile f, double hx, double hz, double ux, double uz)
        {
            double b = -hx * uz + hz * ux;
            if (b > EPSILON) return 1;
            if (b < -EPSILON) return -1;
            return f.side < 0 ? -1 : 1;
        }
    }
}
