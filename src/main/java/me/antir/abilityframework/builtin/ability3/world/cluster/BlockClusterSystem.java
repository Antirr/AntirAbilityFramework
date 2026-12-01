package me.antir.abilityframework.builtin.ability3.world.cluster;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

import javax.annotation.Nonnull;

/**
 * Rigid-body integration for falling {@link BlockCluster}s + debug redraw for anchored ones.
 * Per tick while falling: gravity on the linear velocity, angular-velocity tumble on the
 * orientation quaternion, then a swept per-block collision (substepped ≤0.25 blocks against solid
 * world cells and other anchored clusters). On contact the cluster re-bakes into the grid via
 * {@link Clusters#bake} — orientation quantized to the nearest 90° grid rotation — and every
 * entity despawns through the command buffer. Otherwise the parent moves and all child display
 * entities are re-driven rigidly from the parent transform.
 *
 * <p>Serial system; structural changes (landing despawns) go through the {@link CommandBuffer}.
 */
public final class BlockClusterSystem extends EntityTickingSystem<EntityStore>
{
    private static final float GRAVITY = 24f;
    private static final float TERMINAL_VELOCITY = 40f;
    /** Below this Y the cluster is considered lost to the void and discarded. */
    private static final double VOID_Y = -8;
    /** Max motion per collision substep, in blocks (sweep resolution — prevents floor tunneling). */
    private static final double SWEEP_STEP = 0.25;
    /** Debug shapes redraw every 4th tick (shape lifetime slightly overlaps the cadence). */
    private static final long DEBUG_TICK_MASK = 3;

    @Nonnull
    @Override
    public Query<EntityStore> getQuery() {
        return Query.and(BlockCluster.getComponentType(), TransformComponent.getComponentType());
    }

    @Override
    public void tick(float dt, int index, @Nonnull ArchetypeChunk<EntityStore> chunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        BlockCluster cluster = chunk.getComponent(index, BlockCluster.getComponentType());
        TransformComponent transform = chunk.getComponent(index, TransformComponent.getComponentType());
        if (cluster == null || transform == null) return;

        World world = commandBuffer.getExternalData().getWorld();
        boolean drawTick = Clusters.debugEnabled() && (world.getTick() & DEBUG_TICK_MASK) == 0;
        Ref<EntityStore> self = chunk.getReferenceTo(index);

        if (!cluster.falling)
        {
            // A member was broken/removed last tick — the grid write has landed, judge support now.
            if (cluster.pendingSplit)
            {
                cluster.pendingSplit = false;
                Clusters.splitUnsupported(world, store, self);
            }
            if (drawTick) Clusters.drawDebug(world, cluster, transform.getPosition());
            return;
        }

        // Integrate linear + angular velocity.
        cluster.velocity.y = Math.max(cluster.velocity.y - GRAVITY * dt, -TERMINAL_VELOCITY);
        Vector3f spin = cluster.angularVelocity;
        float spinSpeed = spin.length();
        if (spinSpeed > 1.0e-4f)
        {
            cluster.orientation.premul(new Quaternionf()
                .rotationAxis(spinSpeed * dt, spin.x / spinSpeed, spin.y / spinSpeed, spin.z / spinSpeed));
            cluster.orientation.normalize();
        }

        Vector3d position = transform.getPosition();
        if (position.y < VOID_Y)
        {
            Clusters.discard(self, cluster, ref -> commandBuffer.removeEntity(ref, RemoveReason.REMOVE));
            return;
        }

        // Swept collision: at terminal speed the cluster moves ~2 blocks per tick, so a single
        // post-move probe tunnels through 1-block floors. Substep the motion and stop at the last
        // free position; obstacles are solid world cells AND other anchored clusters' blocks.
        Vector3d motion = new Vector3d(cluster.velocity).mul(dt);
        int steps = Math.max(1, (int) Math.ceil(motion.length() / SWEEP_STEP));
        Vector3d step = motion.div(steps, new Vector3d());
        Vector3d probe = new Vector3d(position);
        Vector3d lastFree = new Vector3d(position);
        boolean landed = false;
        for (int i = 0; i < steps; i++)
        {
            probe.add(step);
            if (Clusters.collidesAt(world, cluster, probe))
            {
                landed = true;
                break;
            }
            lastFree.set(probe);
        }

        if (landed)
        {
            // Re-grid at the last free substep: quantize, settle down until flush, write blocks
            // back, despawn children — the SAME parent stays tracked as an anchored cluster.
            Clusters.land(world, store, self, cluster, lastFree,
                ref -> commandBuffer.removeEntity(ref, RemoveReason.REMOVE));
            return;
        }

        transform.setPosition(lastFree);
        driveChildren(store, cluster, lastFree);
        if (drawTick) Clusters.drawDebug(world, cluster, lastFree);
    }

    private static void driveChildren(Store<EntityStore> store, BlockCluster cluster, Vector3d parentPos)
    {
        Vector3d center = new Vector3d();
        for (var entry : cluster.children.long2ObjectEntrySet())
        {
            Ref<EntityStore> child = entry.getValue();
            if (child == null || !child.isValid()) continue;
            TransformComponent childTransform = store.getComponent(child, TransformComponent.getComponentType());
            if (childTransform == null) continue;
            Clusters.worldCenter(cluster, parentPos, entry.getLongKey(), center);
            childTransform.setPosition(center);
            int value = cluster.blocks.get(entry.getLongKey());
            Rotation3f rotation = Clusters.childRotation(cluster.orientation, BlockCluster.valueRotation(value));
            childTransform.setRotation(rotation);
        }
    }
}
