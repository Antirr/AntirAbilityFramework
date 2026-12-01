package me.antir.abilityframework.builtin.ability3.systems.construct.projectile;

import com.hypixel.hytale.component.*;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.math.raycast.RaycastAABB;
import com.hypixel.hytale.math.shape.Box;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.modules.debug.DebugUtils;
import com.hypixel.hytale.server.core.modules.physics.util.PhysicsMath;
import com.hypixel.hytale.server.core.modules.entity.component.BoundingBox;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.TargetUtil;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ProjectileBehavior;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ConstructActions;
import me.antir.abilityframework.builtin.ability3.systems.construct.behavior.BehaviorStages;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.construct.ConstructMakeup;
import me.antir.abilityframework.builtin.ability3.component.construct.ProjectileReaction;
import me.antir.abilityframework.builtin.ability3.component.runtime.Suspension;
import me.antir.abilityframework.builtin.ability3.core.runner.SuspensionOps;
import me.antir.abilityframework.builtin.ability3.core.query.EntityScan;
import me.antir.abilityframework.builtin.ability3.core.shape.Shape;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.BlockSweep;
import me.antir.abilityframework.data.XorShiftRandom;
import me.antir.abilityframework.builtin.ability3.core.program.ConstructProgram;
import me.antir.abilityframework.builtin.ability3.debug.AbilityDebug;
import me.antir.abilityframework.builtin.ability3.component.resource.ChunkCache;
import me.antir.abilityframework.builtin.ability3.component.resource.ConstructActionStage;
import me.antir.abilityframework.builtin.ability3.world.BlockOps;
import org.joml.Vector3d;
import org.joml.Vector3i;
import org.joml.Vector4d;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;

/**
 * Moves ability projectiles and resolves hits (design doc 8.10): kinematic integration
 * (speed/gravity/drag), swept hit detection from last to current position (block
 * raycast + ray-vs-expanded-AABB for entities), lifecycle action lists through the same
 * compiled-action executor as everything else — any action works anywhere. Suspension:
 * MOTION freezes flight, ACTIONS pauses OnTick pulses, TIMELINE pauses expiry.
 */
public class AbilityProjectileSystem extends EntityTickingSystem<EntityStore>// extends ConstructSystems.ConstructBehaviorSystem<ProjectileBehavior>
{
    @Nonnull
    private static final ComponentType<EntityStore, ProjectileBehavior> ABILITY_PROJECTILE_COMPONENT_TYPE = ProjectileBehavior.componentType();

    /**
     * Opt-in fork/join ticking via the engine's own parallel path (forked command
     * buffers, deterministic merge). Off by default — the engine ships its equivalent
     * (maybeUseParallel) hard-disabled, so treat this as experimental and validate with
     * /aaf bench compare. Global across worlds.
     */
    private static volatile boolean parallelTicking;
    /**
     * Fork/join overhead beats the win below roughly this many live projectiles:
     * benched 2026-06-12 at x0.85 (slower) with ~400 live, x1.70 with ~2.6k, x6.61 with
     * ~5.6k on a 31-worker pool. Archetype chunks grow unbounded, so chunk size is the
     * live count for the (single) projectile archetype.
     */
    private static final int PARALLEL_MIN_ENTITIES = 1024;

    private static final float DEG_TO_RAD = (float) (Math.PI / 180.0);

    /**
     * Per-thread scratch: systems are shared across worlds and each world ticks on its
     * own thread, so per-instance scratch would race. Reused across every projectile a
     * thread ticks — the sweep allocates nothing in steady state.
     */
    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    public static void setParallelTicking(boolean enabled)
    {
        parallelTicking = enabled;
    }

    public static boolean isParallelTicking() {
        return parallelTicking;
    }

    @Override
    public boolean isParallel(int archetypeChunkSize, int taskCount) {
        return parallelTicking && (archetypeChunkSize >= PARALLEL_MIN_ENTITIES || taskCount > 0) && useParallel(archetypeChunkSize, taskCount);
    }

    private static final class Scratch
    {
        final Vector3d from = new Vector3d();
        final Vector3d dir = new Vector3d();
        final Vector3d point = new Vector3d();
        final Vector4d hitLocation = new Vector4d();
        final Vector3i blockHit = new Vector3i();
        final ArrayList<Ref<EntityStore>> candidates = new ArrayList<>();
    }

    @Override
    public Query<EntityStore> getQuery() {
        return Archetype.of(Construct.getComponentType(), ProjectileBehavior.componentType());
    }

    /**
     * Joins the Motion stage so a Steer behavior (Homing, Controlled) always adjusts the velocity
     * this system then integrates. The stage groups are chained Steer → Motion, so this ordering
     * comes from group membership rather than a per-behavior edge — and grouping does not disturb the
     * chunk-prep-before / attachment-after placement, which stays by registration order (those two
     * carry no group edges, so the topological sort keeps them in registration order as the tiebreak).
     */
    @Override
    public com.hypixel.hytale.component.SystemGroup<EntityStore> getGroup() {
        return BehaviorStages.motion();
    }

    @Override
    public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                     @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        ProjectileBehavior projectile = archetypeChunk.getComponent(entityIdx, ABILITY_PROJECTILE_COMPONENT_TYPE);
        Ref<EntityStore> self = archetypeChunk.getReferenceTo(entityIdx);
        if (projectile == null || !self.isValid()) return;

        ConstructProgram def = projectile.program;
        ProjectileBehavior flight = projectile.flight;
        if (def == null || flight == null)
        {
            commandBuffer.removeEntity(self, RemoveReason.REMOVE);
            return;
        }
        TransformComponent transform = commandBuffer.getComponent(self, TransformComponent.getComponentType());
        if (transform == null)
        {
            commandBuffer.removeEntity(self, RemoveReason.REMOVE);
            return;
        }
        Suspension suspension = commandBuffer.getComponent(self, Suspension.getComponentType());
        World world = store.getExternalData().getWorld();

        // In parallel mode lifecycle actions can't run inline (they mutate other
        // entities and use per-world unsynchronized state): stage them for the drain
        // system, which runs them on the world thread later this same tick. Removals
        // move to the drain too so the construct is still valid when its actions run.
        boolean parallel = parallelTicking;
        ConstructActionStage stage = parallel ? commandBuffer.getResource(ConstructActionStage.getResourceType()) : null;

        // Pre-launch hover/stagger (Dagon's swarm): hold spaced out near spawn, dart in front of the
        // owner, then fire toward their aim. Lifetime, OnTick and flight don't run until it launches.
        if (projectile.launchPlan != null)
        {
            if (!Suspension.suspends(suspension, Suspension.MOTION))
                tickPendingLaunch(deltaTime, store, commandBuffer, self, projectile, flight, transform);

            return;
        }

        // Stop-reaction hold: a defender's ProjectileReaction(Stop) froze this projectile on contact.
        // While held, the only per-tick work is a single component lookup — resume the instant that
        // entity drops the reaction (its ability ended) or becomes invalid.
        if (projectile.stoppedByReaction != null)
        {
            if (stillReacting(commandBuffer, projectile.stoppedByReaction, self, ProjectileReaction.Outcome.Stop)) return;
            SuspensionOps.resume(commandBuffer, self, Suspension.MOTION | Suspension.ACTIONS | Suspension.TIMELINE, world.getTick(), world.getTps());
            projectile.stoppedByReaction = null;
            suspension = commandBuffer.getComponent(self, Suspension.getComponentType());
        }

        // Lifetime is the construct's lifetime (a pausable Sequencer expiry installed at spawn),
        // not a per-projectile countdown here — so OnExpire fires only on timeout, never on the
        // tick a hit despawns the projectile. The TIMELINE channel still freezes it via that op.

        if (projectile.runDefTick && !Suspension.suspends(suspension, Suspension.ACTIONS) && !def.onTick.isEmpty())
        {
            if (--projectile.ticksUntilPulse <= 0)
            {
                int interval = Math.max(1, Math.round(def.tickIntervalSeconds.get(projectile.level) * world.getTps()));
                int wait = interval;
                if (!projectile.pulsePhased)
                {
                    // One-time phase offset after the (immediate) first pulse: volley siblings
                    // spread their pulses across the interval instead of all landing together.
                    projectile.pulsePhased = true;
                    wait += ConstructMakeup.pulsePhase(self.getIndex(), interval);
                }
                projectile.ticksUntilPulse = wait;
                if (parallel)
                {
                    stage.stage(self, def.program, def.onTick, null, null);
                }
                else
                {
                    ConstructActions.run(store, commandBuffer, self, def.program, def.onTick, null);
                    if (!self.isValid()) return;
                }
            }
        }

        if (Suspension.suspends(suspension, Suspension.MOTION)) return;

        // Kinematics. dt is the world tick delta in seconds.
        Vector3d velocity = projectile.velocity;
        velocity.y -= flight.gravity.get(projectile.level) * deltaTime;
        float drag = flight.drag.get(projectile.level);
        if (drag > 0.0f) velocity.mul(Math.max(0.0, 1.0 - drag * deltaTime));
        double speed = velocity.length();
        double distance = speed * deltaTime;
        if (distance < 1.0e-9) return;
        Scratch scratch = SCRATCH.get();
        Vector3d from = scratch.from.set(transform.getPosition());
        Vector3d dir = scratch.dir.set(velocity).div(speed);

        // Orient the model along its heading every moving tick (engine projectile convention:
        // body yaw + pitch from velocity, roll from the projectile's own roll). Yaw holds when
        // travelling near-vertically so it doesn't spin. Mutated in place like the position.
        Rotation3f rotation = transform.getRotation();
        if (velocity.x * velocity.x + velocity.z * velocity.z > 1.0e-10) rotation.setYaw(PhysicsMath.headingFromDirection(velocity.x, velocity.z) + flight.modelYaw * DEG_TO_RAD);
        rotation.setPitch(PhysicsMath.pitchFromDirection(velocity.x, velocity.y, velocity.z) + flight.modelPitch * DEG_TO_RAD);
        rotation.setRoll((projectile.rollDegrees + flight.modelRoll) * DEG_TO_RAD);
        // Keep the model's head bone aligned with the body — otherwise it stays at the spawn
        // orientation and the head juts off at an angle (most noticeable on creature models).
        HeadRotation headRotation = commandBuffer.getComponent(self, HeadRotation.getComponentType());
        if (headRotation != null) headRotation.setRotation(rotation);

        // Optional oriented entity-hit volume; resolved once per tick (the behavior stores the
        // authored ShapeValue, the sweep wants the Shape).
        Shape hitShape = flight.hitShape != null ? flight.hitShape.get() : null;
        float hitRadius = flight.hitRadius;

        // Path segment + hit radius, world-thread mode only (debug packets from forked
        // workers are not worth the risk for an experimental mode).
        if (!parallel && AbilityDebug.enabled())
        {
            // Stable per-projectile palette color: each projectile keeps one color across
            // its ticks, distinct from its neighbors (the native varied-color debug style).
            org.joml.Vector3f debugColor = AbilityDebug.colorFor(self.getIndex());
            Vector3d end = new Vector3d(from).fma(distance, dir);
            AbilityDebug.line(world, from, end, debugColor);
            if (hitShape == null)
            {
                // Detection inflates each candidate AABB by hitRadius PER AXIS and sweeps this
                // tick's whole segment — the true envelope is the segment Minkowski-summed with
                // an axis-aligned cube of half-size hitRadius, not a sphere at the segment
                // start. Draw that cube at both ends; consecutive ticks tile the corridor.
                double edge = hitRadius * 2.0;
                AbilityDebug.box(world, from, edge, edge, edge, debugColor);
                AbilityDebug.box(world, end, edge, edge, edge, debugColor);
            }
            // An oriented HitShape draws once its velocity+roll frame is built below.
        }

        Construct tag = commandBuffer.getComponent(self, Construct.getComponentType());
        Ref<EntityStore> owner = tag != null ? tag.owner(store) : null;

        // Block sweep. TargetUtil hard-asserts the world thread (chunk store reads), so
        // parallel mode walks the prep system's chunk snapshot instead.
        // BlockHit.Ignore skips block collision wholesale: the projectile flies through terrain and
        // solid blocks never shadow its entity hits (blockT stays +inf). Only a ProjectileReaction stops it.
        double blockT = Double.POSITIVE_INFINITY;
        int airId = BlockOps.airBlockId();
        // HitFluids: a fluid cell registers as a block hit (same OnHitBlock path + BlockHit outcome).
        boolean hitFluids = flight.hitFluids;
        Vector3i blockHit = flight.blockHit == ProjectileBehavior.BlockHit.Ignore ? null
            : (parallel ? BlockSweep.firstSolid(commandBuffer.getResource(ChunkCache.getResourceType()), airId,
                from, dir, distance + hitRadius, scratch.blockHit, hitFluids)
            : TargetUtil.getTargetBlock(world, (blockId, fluidId) -> blockId != airId || (hitFluids && fluidId != 0),
                from.x, from.y, from.z, dir.x, dir.y, dir.z, distance + hitRadius));
        if (blockHit != null)
        {
            double t = RaycastAABB.intersect(blockHit.x, blockHit.y, blockHit.z, blockHit.x + 1.0,
                blockHit.y + 1.0, blockHit.z + 1.0, from.x, from.y, from.z, dir.x, dir.y, dir.z);
            blockT = Double.isFinite(t) ? Math.max(0.0, t) : distance;
        }

        // Entity sweep: ray vs hit-radius-expanded AABBs of nearby candidates (or, when the
        // construct declares a HitBox, its oriented box swept along the path — see below).
        // Scoped to the collision (tangible) tree — players + collidable mobs, one KD-tree
        // query, never the dropped-item tree. This is the broadphase native projectile
        // collision uses. An oriented box reaches out to half its diagonal, so size the query
        // by whichever envelope is in play.
        Vector3d mid = scratch.point.set(from).fma(distance * 0.5, dir);
        double reach = hitShape != null ? Math.max(hitRadius, hitShape.maxDistanceFromOrigin()) : hitRadius;
        double searchRadius = distance * 0.5 + reach + 3.0;
        // Collect-into-list form: this runs for every moving projectile every tick, so no
        // capturing filter/consumer closures — the per-candidate filtering is inlined below.
        List<Ref<EntityStore>> candidates = scratch.candidates;
        candidates.clear();
        EntityScan.nearby(commandBuffer, mid, searchRadius, EntityScan.Scope.Tangible, candidates);

        // Optional oriented hit-shape: builds the same velocity+roll frame a Velocity-oriented
        // DestroyBlocks uses (local +Z = flight direction, +X/+Y = right/up rolled by the
        // projectile's roll), so entity strikes track the slash/grid block volume instead of a
        // fat radius. Local axes (rx/ry/rz right, ux/uy/uz up, fbx/fby/fbz forward) computed once;
        // each candidate is then tested with the shape's own contains() in that frame (below).
        double rx = 0, ry = 0, rz = 0, ux = 0, uy = 0, uz = 0, fbx = 0, fby = 0, fbz = 0;
        if (hitShape != null)
        {
            fbx = dir.x; fby = dir.y; fbz = dir.z;
            double urefX, urefY, urefZ;
            if (Math.abs(fby) > 0.99) { urefX = 1.0; urefY = 0.0; urefZ = 0.0; }
            else { urefX = 0.0; urefY = 1.0; urefZ = 0.0; }
            double d = urefX * fbx + urefY * fby + urefZ * fbz;
            double u0x = urefX - d * fbx, u0y = urefY - d * fby, u0z = urefZ - d * fbz;
            double u0l = Math.sqrt(u0x * u0x + u0y * u0y + u0z * u0z);
            u0x /= u0l; u0y /= u0l; u0z /= u0l;
            // right0 = up0 × forward
            double r0x = u0y * fbz - u0z * fby;
            double r0y = u0z * fbx - u0x * fbz;
            double r0z = u0x * fby - u0y * fbx;
            double roll = Math.toRadians(projectile.rollDegrees);
            double cs = Math.cos(roll), sn = Math.sin(roll);
            rx = r0x * cs + u0x * sn; ry = r0y * cs + u0y * sn; rz = r0z * cs + u0z * sn;
            ux = u0x * cs - r0x * sn; uy = u0y * cs - r0y * sn; uz = u0z * cs - r0z * sn;

            if (!parallel && AbilityDebug.enabled())
            {
                // The oriented envelope exactly as tested: the HitShape in the velocity+roll
                // frame (right/up/forward local axes), swept along this tick's segment — drawn
                // at both ends so consecutive ticks tile the true corridor. This volume used to
                // be invisible (only the centerline drew), which is precisely the "it hit
                // outside the debug shape" report.
                org.joml.Vector3f debugColor = AbilityDebug.colorFor(self.getIndex());
                hitShape.debugDrawOriented(world, new Vector3d(from),
                    rx, ry, rz, ux, uy, uz, fbx, fby, fbz, debugColor);
                hitShape.debugDrawOriented(world, new Vector3d(from).fma(distance, dir),
                    rx, ry, rz, ux, uy, uz, fbx, fby, fbz, debugColor);
            }
        }

        // The same swept ray that finds blocks finds entities: ray vs (hit-radius
        // expanded) AABBs along this tick's path segment. Entities already struck by
        // this projectile never re-register — one hit per entity, ever.
        boolean pierces = flight.entityHit == ProjectileBehavior.EntityHit.Pierce;
        Ref<EntityStore> hitEntity = null;
        double entityT = Double.POSITIVE_INFINITY;
        java.util.ArrayList<double[]> pierceHits = null; // {t, candidateIndex}, lazy — most ticks hit nothing
        for (int c = 0; c < candidates.size(); c++)
        {
            Ref<EntityStore> candidate = candidates.get(c);
            if (AbilityContext.sameEntity(candidate, self)) continue;
            if (!flight.hitsOwner && !projectile.canHitOwner && owner != null && AbilityContext.sameEntity(candidate, owner)) continue;
            // Never strike the owner's own constructs (sibling barrage shots spawned on the
            // same point, summons, the domain that fired them): otherwise a coincident volley
            // of Stop-mode projectiles latches onto each other and freezes at spawn.
            Construct candidateTag = commandBuffer.getComponent(candidate, Construct.getComponentType());
            if (candidateTag != null && tag != null && candidateTag.isOwnedBy(tag.ownerUuid)) continue;
            if (projectile.hasStruck(candidate)) continue;
            if (flight.hitFilter != null && !flight.hitFilter.test(commandBuffer, owner, candidate)) continue;
            TransformComponent candidateTransform = commandBuffer.getComponent(candidate, TransformComponent.getComponentType());
            if (candidateTransform == null) continue;
            Vector3d position = candidateTransform.getPosition();
            BoundingBox boundingBox = commandBuffer.getComponent(candidate, BoundingBox.getComponentType());
            double minX;
            double minY;
            double minZ;
            double maxX;
            double maxY;
            double maxZ;
            if (boundingBox != null)
            {
                Box box = boundingBox.getBoundingBox();
                minX = position.x + box.getMin().x;
                minY = position.y + box.getMin().y;
                minZ = position.z + box.getMin().z;
                maxX = position.x + box.getMax().x;
                maxY = position.y + box.getMax().y;
                maxZ = position.z + box.getMax().z;
            }
            else
            {
                minX = position.x - 0.4;
                minY = position.y;
                minZ = position.z - 0.4;
                maxX = position.x + 0.4;
                maxY = position.y + 1.8;
                maxZ = position.z + 0.4;
            }
            double t;
            if (hitShape != null)
            {
                // Test the entity's AABB against the oriented shape swept along this tick's flight.
                // Project the entity centre + half-extents into the local frame, find the point of
                // the entity box nearest the shape's swept centreline (forward clamped into the
                // [0, distance] sweep, the other axes pulled toward 0 by the entity's own extent),
                // then let the shape's own contains() decide — exact for a box, a correct convex
                // nearest-point overlap test for disc/sphere.
                double ccx = (minX + maxX) * 0.5, ccy = (minY + maxY) * 0.5, ccz = (minZ + maxZ) * 0.5;
                double ehx = (maxX - minX) * 0.5, ehy = (maxY - minY) * 0.5, ehz = (maxZ - minZ) * 0.5;
                double relx = ccx - from.x, rely = ccy - from.y, relz = ccz - from.z;
                double lr = relx * rx + rely * ry + relz * rz;
                double lu = relx * ux + rely * uy + relz * uz;
                double lf = relx * fbx + rely * fby + relz * fbz;
                double er = ehx * Math.abs(rx) + ehy * Math.abs(ry) + ehz * Math.abs(rz);
                double eu = ehx * Math.abs(ux) + ehy * Math.abs(uy) + ehz * Math.abs(uz);
                double ef = ehx * Math.abs(fbx) + ehy * Math.abs(fby) + ehz * Math.abs(fbz);
                double cf = Math.max(0.0, Math.min(distance, lf)); // nearest projectile position on the sweep
                if (!hitShape.contains(nearestToZero(lr, er), nearestToZero(lu, eu), nearestToZero(lf - cf, ef)))
                    continue;
                t = cf;
            }
            else
            {
                t = RaycastAABB.intersect(minX - hitRadius, minY - hitRadius, minZ - hitRadius,
                        maxX + hitRadius, maxY + hitRadius, maxZ + hitRadius,
                        from.x, from.y, from.z, dir.x, dir.y, dir.z);
                if (!Double.isFinite(t) || t < 0.0 || t > distance) continue;
            }
            if (pierces)
            {
                if (pierceHits == null) pierceHits = new java.util.ArrayList<>(4);
                pierceHits.add(new double[] {t, c});
            }
            else if (t < entityT)
            {
                entityT = t;
                hitEntity = candidate;
            }
        }

        if (pierces && pierceHits != null)
        {
            // Strike everything crossed this tick (nearest first, never past a wall),
            // then keep flying — the projectile passes through.
            pierceHits.sort((a, b) -> Double.compare(a[0], b[0]));
            for (double[] hit : pierceHits)
            {
                if (hit[0] > blockT) break;
                Ref<EntityStore> target = candidates.get((int) hit[1]);
                projectile.struck.add(target);
                Vector3d hitPoint = scratch.point.set(from).fma(hit[0], dir);
                if (!parallel && AbilityDebug.enabled()) AbilityDebug.marker(world, hitPoint, DebugUtils.COLOR_RED);
                if (parallel)
                {
                    // Pierce flies on: never despawn after the list.
                    stage.stageHit(self, def.program, def.onHitEntity, target,
                            scratch.hitLocation.set(hitPoint.x, hitPoint.y, hitPoint.z, 1.0), false);
                }
                else
                {
                    ConstructActions.runWithHit(store, commandBuffer, self, def.program, def.onHitEntity, target,
                            scratch.hitLocation.set(hitPoint.x, hitPoint.y, hitPoint.z, 1.0));
                    if (!self.isValid()) return;
                }
            }
        }
        else if (hitEntity != null && entityT <= blockT)
        {
            Vector3d hitPoint = scratch.point.set(from).fma(entityT, dir);
            // Defender interception: a ProjectileReaction on the struck entity can deflect, freeze or
            // phase-through this shot before it commits its normal hit (consulted on contact only;
            // sequential mode — parallel staging defers actions, so reactions run in the default path).
            int reaction = parallel ? REACTION_NONE
                : resolveReaction(store, commandBuffer, self, projectile, hitEntity, hitPoint, world);
            if (reaction == REACTION_HANDLED) return;
            if (reaction == REACTION_IGNORE)
            {
                projectile.struck.add(hitEntity); // transparent henceforth; fall through to block / move
            }
            else
            {
                // Despawn: the first entity struck ends the flight. Stop: the projectile latches —
                // halts at the contact point (velocity zeroed) and keeps ticking until its lifetime expires.
                projectile.struck.add(hitEntity);
                if (flight.entityHit == ProjectileBehavior.EntityHit.Stop) projectile.velocity.set(0.0, 0.0, 0.0);
                transform.setPosition(hitPoint);
                if (!parallel && AbilityDebug.enabled()) AbilityDebug.marker(world, hitPoint, DebugUtils.COLOR_RED);
                boolean despawn = flight.entityHit == ProjectileBehavior.EntityHit.Despawn;
                if (parallel)
                {
                    stage.stageHit(self, def.program, def.onHitEntity, hitEntity,
                        scratch.hitLocation.set(hitPoint.x, hitPoint.y, hitPoint.z, 1.0), despawn);
                }
                else
                {
                    ConstructActions.runWithHit(store, commandBuffer, self, def.program, def.onHitEntity,
                        hitEntity, scratch.hitLocation.set(hitPoint.x, hitPoint.y, hitPoint.z, 1.0));
                    if (despawn) commandBuffer.removeEntity(self, RemoveReason.REMOVE);
                }
                return;
            }
        }

        if (blockHit != null && blockT <= distance)
        {
            // Halt at the face. Stop-mode projectiles stay alive: their own actions
            // (OnTick DestroyBlocks) must clear the path before they move on — weak
            // blocks barely slow them, tough ones grind, unbreakables hold them until
            // lifetime expiry. Despawn-mode runs OnHitBlock once and dies (fireballs).
            transform.setPosition(scratch.point.set(from).fma(Math.max(0.0, blockT - 0.02), dir));
            if (!parallel && AbilityDebug.enabled())
            {
                AbilityDebug.marker(world, transform.getPosition(), DebugUtils.COLOR_OLIVE);
            }
            boolean despawn = flight.blockHit != ProjectileBehavior.BlockHit.Stop;
            if (parallel)
            {
                stage.stageHit(self, def.program, def.onHitBlock, null, null, despawn);
            }
            else
            {
                ConstructActions.run(store, commandBuffer, self, def.program, def.onHitBlock, null);
                if (despawn) commandBuffer.removeEntity(self, RemoveReason.REMOVE);
            }
            return;
        }

        transform.setPosition(scratch.point.set(from).fma(distance, dir));
    }

    /**
     * The coordinate of the interval {@code [v - extent, v + extent]} nearest to 0 — i.e. the point
     * of an entity's projected extent along one local axis closest to the shape's centre. Zero when
     * the interval straddles the origin (the entity overlaps that axis's centre plane).
     */
    private static double nearestToZero(double v, double extent)
    {
        if (v > extent) return v - extent;
        if (v < -extent) return v + extent;
        return 0.0;
    }

    private static final int REACTION_NONE = 0;
    private static final int REACTION_IGNORE = 1;
    private static final int REACTION_HANDLED = 2;

    /**
     * Defender-side ProjectileReaction at the moment of contact. HANDLED = the reaction took over
     * (Stop freezes the projectile in place until the component is gone; Redirect reflects it,
     * keeping the original owner but lifting owner-immunity so it can hit the caster); IGNORE =
     * phase through this entity; NONE = no reaction (or React, which runs the defender's actions
     * and lets the projectile's normal hit proceed).
     */
    private int resolveReaction(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self,
                                ProjectileBehavior projectile, Ref<EntityStore> target, Vector3d hitPoint, World world)
    {
        ProjectileReaction reaction = commandBuffer.getComponent(target, ProjectileReaction.getComponentType());
        if (reaction == null) return REACTION_NONE;
        if (reaction.filter != null && !reaction.filter.test(commandBuffer, target, self)) return REACTION_NONE;
        switch (reaction.outcome)
        {
            case Ignore:
                return REACTION_IGNORE;
            case Stop:
            {
                projectile.velocity.set(0.0, 0.0, 0.0);
                projectile.stoppedByReaction = target;
                TransformComponent selfTransform = commandBuffer.getComponent(self, TransformComponent.getComponentType());
                if (selfTransform != null) selfTransform.setPosition(hitPoint);
                SuspensionOps.suspend(commandBuffer, self, Suspension.MOTION | Suspension.ACTIONS | Suspension.TIMELINE,
                    world.getTick(), world.getTps());
                return REACTION_HANDLED;
            }
            case Redirect:
                projectile.velocity.negate();
                projectile.canHitOwner = true;
                projectile.struck.add(target);
                return REACTION_HANDLED;
            case React:
                if (reaction.program != null && !reaction.reactActions.isEmpty())
                    ConstructActions.runWithHit(store, commandBuffer, target, reaction.program, reaction.reactActions,
                        self, new Vector4d(hitPoint.x, hitPoint.y, hitPoint.z, 1.0));
                return REACTION_NONE;
        }
        return REACTION_NONE;
    }

    /** Whether {@code entity} still carries a matching reaction of {@code outcome} (the Stop release check). */
    private boolean stillReacting(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity,
                                  Ref<EntityStore> self, ProjectileReaction.Outcome outcome)
    {
        if (entity == null || !entity.isValid()) return false;
        ProjectileReaction reaction = commandBuffer.getComponent(entity, ProjectileReaction.getComponentType());
        if (reaction == null || reaction.outcome != outcome) return false;
        return reaction.filter == null || reaction.filter.test(commandBuffer, entity, self);
    }

    private static final double OWNER_EYE_HEIGHT = 1.5;

    /**
     * One pre-launch tick: face where it will fly, hover spaced out until its turn nears, dart to a
     * point in front of the owner, then launch toward the owner's aim. Falls back to firing along its
     * current facing if the owner is gone, so a pending projectile never hangs in the air forever.
     */
    private void tickPendingLaunch(float dt, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                   Ref<EntityStore> self, ProjectileBehavior projectile, ProjectileBehavior flight,
                                   TransformComponent transform)
    {
        ProjectileBehavior.LaunchPlan plan = projectile.launchPlan;
        Construct tag = commandBuffer.getComponent(self, Construct.getComponentType());
        Ref<EntityStore> owner = tag != null ? tag.owner(store) : null;

        Vector3d eye = null;
        Vector3d look = null;
        if (owner != null && owner.isValid())
        {
            TransformComponent ownerTransform = commandBuffer.getComponent(owner, TransformComponent.getComponentType());
            HeadRotation ownerHead = commandBuffer.getComponent(owner, HeadRotation.getComponentType());
            if (ownerTransform != null && ownerHead != null)
            {
                eye = new Vector3d(ownerTransform.getPosition()).add(0.0, OWNER_EYE_HEIGHT, 0.0);
                look = new Vector3d(ownerHead.getDirection());
                if (look.lengthSquared() < 1.0e-9) look = null; else look.normalize();
            }
        }
        if (eye == null || look == null)
        {
            launchNow(projectile, flight, transform, null, null, tag != null ? tag.rngSeed : 0);
            return;
        }

        // Face where it will fly (with the model orientation offsets), every pending tick.
        Rotation3f rotation = transform.getRotation();
        if (look.x * look.x + look.z * look.z > 1.0e-10)
            rotation.setYaw(PhysicsMath.headingFromDirection(look.x, look.z) + flight.modelYaw * DEG_TO_RAD);
        rotation.setPitch(PhysicsMath.pitchFromDirection(look.x, look.y, look.z) + flight.modelPitch * DEG_TO_RAD);
        rotation.setRoll((projectile.rollDegrees + flight.modelRoll) * DEG_TO_RAD);
        HeadRotation selfHead = commandBuffer.getComponent(self, HeadRotation.getComponentType());
        if (selfHead != null) selfHead.setRotation(rotation);

        plan.delayTicks--;
        if (plan.delayTicks > plan.gatherTicks) return; // waiting its turn: hover in place, spaced out
        if (plan.delayTicks > 0)
        {
            // Its turn nears: glide to a point in front of the owner (exponential approach).
            Vector3d gatherPoint = new Vector3d(eye).fma(plan.gatherDistance, look);
            Vector3d position = transform.getPosition();
            double alpha = plan.gatherSmoothing <= 0.0f ? 1.0 : 1.0 - Math.exp(-plan.gatherSmoothing * dt);
            position.add((gatherPoint.x - position.x) * alpha, (gatherPoint.y - position.y) * alpha,
                    (gatherPoint.z - position.z) * alpha);
            return;
        }
        launchNow(projectile, flight, transform, eye, look, tag != null ? tag.rngSeed : 0);
    }

    /**
     * Snaps the projectile to its launch point (in front of the owner, plus a small perpendicular jitter)
     * and sends it toward {@code eye + look * aimDistance} so jittered shots still converge on the aim.
     */
    private void launchNow(ProjectileBehavior projectile, ProjectileBehavior flight, TransformComponent transform,
                           Vector3d eye, Vector3d look, int seed)
    {
        ProjectileBehavior.LaunchPlan plan = projectile.launchPlan;
        float speed = flight.speed.get(projectile.level) * plan.speedScale;
        if (eye != null && look != null)
        {
            Vector3d origin = new Vector3d(eye).fma(plan.gatherDistance, look);
            if (plan.jitter > 0.0f)
            {
                Vector3d reference = Math.abs(look.y) > 0.99 ? new Vector3d(1.0, 0.0, 0.0) : new Vector3d(0.0, 1.0, 0.0);
                Vector3d right = new Vector3d(look).cross(reference);
                if (right.lengthSquared() < 1.0e-9) right.set(1.0, 0.0, 0.0); else right.normalize();
                Vector3d up = new Vector3d(right).cross(look).normalize();
                XorShiftRandom rng = new XorShiftRandom();
                rng.seed(seed * 2654435761L + 1L);
                origin.fma((rng.nextFloat() * 2.0f - 1.0f) * plan.jitter, right)
                      .fma((rng.nextFloat() * 2.0f - 1.0f) * plan.jitter, up);
            }
            transform.setPosition(origin);
            Vector3d direction = new Vector3d(eye).fma(plan.aimDistance, look).sub(origin);
            if (direction.lengthSquared() < 1.0e-9) direction.set(look);
            direction.normalize();
            projectile.velocity.set(direction).mul(speed);
        }
        else if (projectile.velocity.lengthSquared() < 1.0e-9)
        {
            projectile.velocity.set(0.0, 0.0, speed);
        }
        else
        {
            projectile.velocity.normalize().mul(speed);
        }
        projectile.launchPlan = null;
    }
}
