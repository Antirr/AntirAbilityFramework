package me.antir.abilityframework.builtin.ability3.world.cluster;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.shape.Box;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.protocol.DebugShape;
import com.hypixel.hytale.server.core.asset.type.blockhitbox.BlockBoundingBoxes;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.Rotation;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.RotationTuple;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.entity.entities.BlockEntity;
import com.hypixel.hytale.server.core.modules.debug.DebugUtils;
import com.hypixel.hytale.server.core.modules.entity.component.BoundingBox;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.hitboxcollision.HitboxCollision;
import com.hypixel.hytale.server.core.modules.entity.hitboxcollision.HitboxCollisionConfig;
import com.hypixel.hytale.server.core.universe.world.SetBlockSettings;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import me.antir.abilityframework.builtin.ability3.world.BlockBatch;
import me.antir.abilityframework.builtin.ability3.world.BlockOps;
import me.antir.abilityframework.builtin.ability3.world.Sections;
import org.joml.Matrix4d;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3i;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

/**
 * Service layer for {@link BlockCluster} entities.
 *
 * <p><b>Anchored clusters are grid-resident</b>: their blocks stay real world blocks — doors open,
 * chests hold items, players place and break them natively — and the cluster is just a tracked cell
 * set on an invisible parent entity. {@code ClusterBlockEvents} feeds natural placement (adjacent
 * blocks auto-join) and breaking (members leave the set + a support re-check schedules) into the
 * set. Only when a piece <b>falls</b> do its blocks lift out of the grid into child
 * {@code BlockEntity} display entities driven rigidly by {@link BlockClusterSystem}; on landing the
 * piece re-grids (orientation quantized to the nearest 90°, then settled downward until flush) and
 * becomes an anchored cluster again — same parent entity, still tracked, physics dormant until
 * support is lost once more.
 *
 * <p>Support rule: a connected component stays anchored while any member touches a solid non-member
 * block below or to a side; components without such contact detach and fall.
 */
public final class Clusters
{
    public static final int MAX_BLOCKS = 512;
    /** How far selection/interaction rays reach, in blocks. */
    public static final double RAY_DISTANCE = 60.0;
    /** Default tumble intensity (rad/s scale) for detached pieces. */
    public static final float DEFAULT_TUMBLE = 1.6f;
    /** Grid writes: skip per-block particles, wake neighbour physics. */
    private static final int GRID_SETTINGS = SetBlockSettings.NO_SEND_PARTICLES | SetBlockSettings.PERFORM_BLOCK_UPDATE;
    /** How many extra cells a landing piece may settle downward to rest flush. */
    private static final int MAX_SETTLE = 4;
    private static final Vector3f COLOR_ANCHORED = DebugUtils.COLOR_CYAN;
    private static final Vector3f COLOR_SUPPORTED = DebugUtils.COLOR_LIME;
    private static final Vector3f COLOR_FALLING = DebugUtils.COLOR_RED;
    private static final float DEBUG_SECONDS = 0.35f;
    /** Sides + below — the directions a neighbour can hold a block up from (never from above). */
    private static final int[][] SUPPORT_DIRS = {{0, -1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};

    private static final List<Ref<EntityStore>> ACTIVE = new ArrayList<>();
    private static volatile boolean debugEnabled;

    private Clusters()
    {
    }

    public static boolean debugEnabled() {
        return debugEnabled;
    }

    public static boolean toggleDebug()
    {
        debugEnabled = !debugEnabled;
        return debugEnabled;
    }

    /** A cluster cell hit by a look ray or owning a world cell. */
    public record ClusterHit(Ref<EntityStore> parent, BlockCluster cluster, long packedLocal) {}

    /** Live anchored+falling parent refs (pruned of dead entries). */
    public static List<Ref<EntityStore>> active()
    {
        ACTIVE.removeIf(ref -> !ref.isValid());
        return ACTIVE;
    }

    /**
     * Tracks every non-air block in the [a,b] box as a new anchored cluster. The blocks STAY in the
     * world grid (fully interactable) — only membership is recorded. Returns a user-facing message.
     */
    public static String create(World world, Store<EntityStore> store, Vector3i a, Vector3i b, boolean hardCollision)
    {
        Vector3i min = new Vector3i(Math.min(a.x, b.x), Math.min(a.y, b.y), Math.min(a.z, b.z));
        Vector3i max = new Vector3i(Math.max(a.x, b.x), Math.max(a.y, b.y), Math.max(a.z, b.z));
        long volume = (long) (max.x - min.x + 1) * (max.y - min.y + 1) * (max.z - min.z + 1);
        if (volume > 32L * MAX_BLOCKS)
            return "Selection volume " + volume + " is unreasonably large — pick a tighter box.";

        int air = BlockOps.airBlockId();
        BlockCluster cluster = new BlockCluster();
        cluster.origin.set(min);
        cluster.hardCollision = hardCollision;
        for (int x = min.x; x <= max.x; x++)
        {
            for (int y = min.y; y <= max.y; y++)
            {
                for (int z = min.z; z <= max.z; z++)
                {
                    BlockSection section = Sections.blockSection(world, x, y, z);
                    if (section == null) continue;
                    int id = section.get(x, y, z);
                    if (id == air || id == 0) continue;
                    // Filler cells belong to a multi-block hitbox owner; the owner cell carries the block.
                    if (section.getFiller(x, y, z) != 0) continue;
                    if (cluster.blocks.size() >= MAX_BLOCKS)
                        return "Selection holds more than " + MAX_BLOCKS + " blocks — pick a smaller region.";
                    cluster.blocks.put(BlockCluster.pack(x - min.x, y - min.y, z - min.z),
                        BlockCluster.packValue(id, section.getRotationIndex(x, y, z)));
                }
            }
        }
        if (cluster.blocks.isEmpty()) return "No blocks in the selection.";

        setPivotToCentroid(cluster);
        ACTIVE.add(spawnParent(store, cluster, anchoredParentPos(cluster)));
        return "Cluster tracked: " + cluster.blocks.size() + " blocks (still normal, interactable world blocks)."
            + " Place adjacent blocks to grow it; break blocks to split it. /aaf cluster break|drop|split|debug";
    }

    /**
     * Walks the look ray cell-by-cell until it hits either a cell owned by an anchored cluster
     * (hit) or any other solid world block (miss — no targeting through walls).
     */
    @Nullable
    public static ClusterHit raycast(World world, Vector3d from, Vector3d dir, double maxDistance)
    {
        int air = BlockOps.airBlockId();
        Vector3d point = new Vector3d();
        long lastCell = Long.MIN_VALUE;
        for (double t = 0; t <= maxDistance; t += 0.1)
        {
            point.set(from).fma(t, dir);
            int cx = (int) Math.floor(point.x);
            int cy = (int) Math.floor(point.y);
            int cz = (int) Math.floor(point.z);
            long cellKey = BlockCluster.pack(cx, cy, cz);
            if (cellKey == lastCell) continue;
            lastCell = cellKey;

            ClusterHit hit = anchoredOwner(cx, cy, cz);
            if (hit != null) return hit;
            if (Sections.blockId(world, cx, cy, cz) != air) return null;
        }
        return null;
    }

    /** The anchored cluster owning a world cell, or null. */
    @Nullable
    public static ClusterHit anchoredOwner(int x, int y, int z)
    {
        for (Ref<EntityStore> ref : active())
        {
            BlockCluster cluster = ref.getStore().getComponent(ref, BlockCluster.getComponentType());
            if (cluster == null || cluster.falling) continue;
            long packedLocal = BlockCluster.pack(x - cluster.origin.x, y - cluster.origin.y, z - cluster.origin.z);
            if (cluster.blocks.containsKey(packedLocal)) return new ClusterHit(ref, cluster, packedLocal);
        }
        return null;
    }

    /** The anchored cluster with a member 6-adjacent to a world cell, or null (used by auto-join on place). */
    @Nullable
    public static ClusterHit anchoredNeighbour(int x, int y, int z)
    {
        for (Ref<EntityStore> ref : active())
        {
            BlockCluster cluster = ref.getStore().getComponent(ref, BlockCluster.getComponentType());
            if (cluster == null || cluster.falling) continue;
            int lx = x - cluster.origin.x;
            int ly = y - cluster.origin.y;
            int lz = z - cluster.origin.z;
            if (cluster.blocks.containsKey(BlockCluster.pack(lx + 1, ly, lz))
                || cluster.blocks.containsKey(BlockCluster.pack(lx - 1, ly, lz))
                || cluster.blocks.containsKey(BlockCluster.pack(lx, ly + 1, lz))
                || cluster.blocks.containsKey(BlockCluster.pack(lx, ly - 1, lz))
                || cluster.blocks.containsKey(BlockCluster.pack(lx, ly, lz + 1))
                || cluster.blocks.containsKey(BlockCluster.pack(lx, ly, lz - 1)))
                return new ClusterHit(ref, cluster, BlockCluster.pack(lx, ly, lz));
        }
        return null;
    }

    /**
     * Adds a just-placed world block to an anchored cluster (the block stays in the grid; id and
     * rotation are re-read at lift time, so a placeholder value is fine).
     */
    public static void join(BlockCluster cluster, long packedLocal)
    {
        if (cluster.blocks.size() < MAX_BLOCKS) cluster.blocks.putIfAbsent(packedLocal, 0);
    }

    /**
     * Removes a member cell (the grid block itself is handled by the caller — the engine's own
     * break flow, or an explicit clear) and schedules a support re-check for the next tick, when
     * the grid write has landed.
     */
    public static void leave(BlockCluster cluster, long packedLocal)
    {
        cluster.blocks.remove(packedLocal);
        cluster.pendingSplit = true;
    }

    /** Command-driven break of the aimed member: clears the grid cell too (no drops — test tool). */
    public static String removeBlock(World world, ClusterHit hit)
    {
        int air = BlockOps.airBlockId();
        BlockCluster cluster = hit.cluster();
        long packed = hit.packedLocal();
        BlockBatch batch = new BlockBatch(world, GRID_SETTINGS);
        batch.set(cluster.origin.x + BlockCluster.unpackX(packed), cluster.origin.y + BlockCluster.unpackY(packed),
            cluster.origin.z + BlockCluster.unpackZ(packed), air, BlockType.getAssetMap().getAsset(air), 0);
        batch.flush();
        leave(cluster, packed);
        return "Block removed — support re-check next tick.";
    }

    /**
     * Flood-fills an anchored cluster into connected components and lifts every unsupported
     * component into its own falling cluster. Returns a summary message.
     */
    public static String splitUnsupported(World world, Store<EntityStore> store, Ref<EntityStore> parentRef)
    {
        BlockCluster cluster = parentRef.getStore().getComponent(parentRef, BlockCluster.getComponentType());
        if (cluster == null) return "Cluster is gone.";
        if (cluster.falling) return "Cluster is already falling.";
        if (cluster.blocks.isEmpty())
        {
            removeParent(store, parentRef);
            return "Cluster is now empty — untracked.";
        }

        // Judge every component against the CURRENT grid before any detach mutates the set —
        // a detached piece's blocks are still solid until its lift batch runs, and must not
        // count as support for its neighbours.
        List<LongArrayList> unsupported = new ArrayList<>();
        for (LongArrayList component : components(cluster))
            if (!isSupported(world, cluster, component)) unsupported.add(component);

        int detachedBlocks = 0;
        for (LongArrayList component : unsupported)
        {
            detachedBlocks += component.size();
            detach(world, store, cluster, component, DEFAULT_TUMBLE);
        }
        int remaining = cluster.blocks.size();
        if (remaining == 0) removeParent(store, parentRef);
        return unsupported.isEmpty()
            ? "All " + remaining + " blocks are supported — nothing fell."
            : unsupported.size() + " piece(s) (" + detachedBlocks + " blocks) broke off and are falling; "
                + remaining + " blocks remain anchored.";
    }

    /** Puts a whole anchored cluster into free fall with a random tumble of the given intensity. */
    public static String drop(World world, Store<EntityStore> store, Ref<EntityStore> parentRef, BlockCluster cluster, float tumble)
    {
        if (cluster.falling) return "Cluster is already falling.";
        lift(world, store, parentRef, cluster, tumble);
        return cluster.falling ? "Dropped " + cluster.blocks.size() + " blocks" + (tumble > 0 ? " with tumble." : ".")
            : "Nothing to drop (members were already gone).";
    }

    /**
     * Transition anchored → falling: re-reads each member's id/rotation from the grid (dropping
     * phantoms whose cell went air under us), clears the grid copies in one batch, spawns the child
     * display entities, and starts physics with a random tumble.
     */
    public static void lift(World world, Store<EntityStore> store, Ref<EntityStore> parentRef, BlockCluster cluster, float tumble)
    {
        int air = BlockOps.airBlockId();
        BlockType airType = BlockType.getAssetMap().getAsset(air);
        BlockBatch batch = new BlockBatch(world, GRID_SETTINGS, true);

        LongArrayList phantoms = new LongArrayList();
        for (long packed : cluster.blocks.keySet())
        {
            int x = cluster.origin.x + BlockCluster.unpackX(packed);
            int y = cluster.origin.y + BlockCluster.unpackY(packed);
            int z = cluster.origin.z + BlockCluster.unpackZ(packed);
            BlockSection section = Sections.blockSection(world, x, y, z);
            int id = section != null ? section.get(x, y, z) : 0;
            if (id == air || id == 0)
            {
                phantoms.add(packed);
                continue;
            }
            cluster.blocks.put(packed, BlockCluster.packValue(id, section.getRotationIndex(x, y, z)));
            batch.set(x, y, z, air, airType, 0);
        }
        for (int i = 0; i < phantoms.size(); i++) cluster.blocks.remove(phantoms.getLong(i));
        if (cluster.blocks.isEmpty()) return;
        batch.flush();

        setPivotToCentroid(cluster);
        Vector3d parentPos = anchoredParentPos(cluster);
        TransformComponent transform = store.getComponent(parentRef, TransformComponent.getComponentType());
        if (transform != null) transform.setPosition(parentPos);

        cluster.falling = true;
        cluster.velocity.set(0);
        cluster.orientation.identity();
        randomTumble(cluster.angularVelocity, tumble);
        spawnChildren(store, cluster, parentPos);
    }

    /**
     * Transition falling → anchored, at the landing position: quantizes the orientation to the
     * nearest 90° grid rotation, re-maps every block to its world cell (composing block rotations
     * with the cluster rotation), settles the whole piece downward until it rests flush against
     * something solid, writes the blocks back into the grid, despawns the children, and keeps the
     * SAME parent entity tracked as an anchored cluster — dormant until support is lost again.
     * Returns how many blocks were lost to occupied target cells.
     */
    public static int land(World world, Store<EntityStore> store, Ref<EntityStore> parentRef, BlockCluster cluster,
                           Vector3d landPos, Consumer<Ref<EntityStore>> childRemover)
    {
        Vector3f euler = cluster.orientation.getEulerAnglesYXZ(new Vector3f());
        RotationTuple quantized = RotationTuple.of(
            Rotation.closestOfDegrees((float) Math.toDegrees(euler.y)),
            Rotation.closestOfDegrees((float) Math.toDegrees(euler.x)),
            Rotation.closestOfDegrees((float) Math.toDegrees(euler.z)));

        // Re-map: block → target world cell under the quantized rotation.
        Long2IntOpenHashMap cells = new Long2IntOpenHashMap(cluster.blocks.size());
        Vector3d center = new Vector3d();
        for (var entry : cluster.blocks.long2IntEntrySet())
        {
            localCenter(entry.getLongKey(), cluster.pivot, center);
            quantized.rotatedVector(center).add(landPos);
            int id = BlockCluster.valueId(entry.getIntValue());
            RotationTuple composed = RotationTuple.compose(quantized, RotationTuple.get(BlockCluster.valueRotation(entry.getIntValue())));
            cells.put(BlockCluster.pack((int) Math.floor(center.x), (int) Math.floor(center.y), (int) Math.floor(center.z)),
                BlockCluster.packValue(id, composed.index()));
        }

        // Settle: drop the whole piece cell-by-cell until something solid blocks it, so it rests
        // flush instead of freezing a block above whatever it hit.
        int air = BlockOps.airBlockId();
        int settle = 0;
        while (settle < MAX_SETTLE && canShiftDown(world, cells, settle + 1, air)) settle++;

        // Rebuild the cluster as anchored at the settled cells and write the grid.
        int skipped = 0;
        Vector3i newOrigin = null;
        BlockBatch batch = new BlockBatch(world, GRID_SETTINGS, true);
        LongOpenHashSet placed = new LongOpenHashSet(cells.size());
        Long2IntOpenHashMap newBlocks = new Long2IntOpenHashMap(cells.size());
        for (var entry : cells.long2IntEntrySet())
        {
            int x = BlockCluster.unpackX(entry.getLongKey());
            int y = BlockCluster.unpackY(entry.getLongKey()) - settle;
            int z = BlockCluster.unpackZ(entry.getLongKey());
            int id = BlockCluster.valueId(entry.getIntValue());
            BlockType type = BlockType.getAssetMap().getAsset(id);
            // No section means nowhere to land (past the world, at any height).
            BlockSection target = Sections.blockSection(world, x, y, z);
            if (type == null || target == null || target.get(x, y, z) != air)
            {
                skipped++;
                continue;
            }
            if (newOrigin == null) newOrigin = new Vector3i(x, y, z);
            else newOrigin.set(Math.min(newOrigin.x, x), Math.min(newOrigin.y, y), Math.min(newOrigin.z, z));
            batch.set(x, y, z, id, type, BlockCluster.valueRotation(entry.getIntValue()));
            placed.add(BlockCluster.pack(x, y, z));
        }

        for (Ref<EntityStore> child : cluster.children.values())
            if (child != null && child.isValid()) childRemover.accept(child);
        cluster.children.clear();

        if (newOrigin == null)
        {
            // Everything was lost to occupied cells — nothing left to track.
            removeParent(store, parentRef);
            return skipped;
        }
        batch.flush();

        for (var entry : cells.long2IntEntrySet())
        {
            int x = BlockCluster.unpackX(entry.getLongKey());
            int y = BlockCluster.unpackY(entry.getLongKey()) - settle;
            int z = BlockCluster.unpackZ(entry.getLongKey());
            if (!placed.contains(BlockCluster.pack(x, y, z))) continue; // lost to an occupied cell
            newBlocks.put(BlockCluster.pack(x - newOrigin.x, y - newOrigin.y, z - newOrigin.z), entry.getIntValue());
        }
        cluster.blocks.clear();
        cluster.blocks.putAll(newBlocks);
        cluster.origin.set(newOrigin);
        cluster.falling = false;
        cluster.pendingSplit = false;
        cluster.velocity.set(0);
        cluster.angularVelocity.set(0, 0, 0);
        cluster.orientation.identity();
        setPivotToCentroid(cluster);
        TransformComponent transform = store.getComponent(parentRef, TransformComponent.getComponentType());
        if (transform != null) transform.setPosition(anchoredParentPos(cluster));
        return skipped;
    }

    /** Whether every target cell, shifted down by dy, is free (own cells are air — they were lifted). */
    private static boolean canShiftDown(World world, Long2IntOpenHashMap cells, int dy, int air)
    {
        for (long packed : cells.keySet())
        {
            int x = BlockCluster.unpackX(packed);
            int y = BlockCluster.unpackY(packed) - dy;
            int z = BlockCluster.unpackZ(packed);
            if (Sections.belowWorld(world, x, y, z)) return false;
            if (Sections.aboveWorld(world, x, y, z)) continue;
            if (cells.containsKey(BlockCluster.pack(x, y, z))) continue; // our own (still-air) footprint
            int id = Sections.blockId(world, x, y, z);
            if (id != air && id != 0) return false;
        }
        return true;
    }

    /** Untracks an anchored cluster, leaving its blocks as plain world blocks. */
    public static void dissolve(Store<EntityStore> store, Ref<EntityStore> parentRef)
    {
        removeParent(store, parentRef);
    }

    /** Despawns a falling cluster and its children without writing any blocks back (they are lost). */
    public static void discard(Ref<EntityStore> parentRef, BlockCluster cluster, Consumer<Ref<EntityStore>> remover)
    {
        for (Ref<EntityStore> child : cluster.children.values())
            if (child != null && child.isValid()) remover.accept(child);
        cluster.children.clear();
        remover.accept(parentRef);
        ACTIVE.remove(parentRef);
    }

    /**
     * Collision probe for a falling cluster at a candidate parent position: any block whose own
     * cell or the cell just below it holds a solid world block. Anchored clusters need no special
     * case any more — their blocks ARE world blocks.
     */
    public static boolean collidesAt(World world, BlockCluster cluster, Vector3d parentPos)
    {
        int air = BlockOps.airBlockId();
        Vector3d center = new Vector3d();
        for (long packed : cluster.blocks.keySet())
        {
            worldCenter(cluster, parentPos, packed, center);
            int x = (int) Math.floor(center.x);
            int ownY = (int) Math.floor(center.y);
            int belowY = (int) Math.floor(center.y - 0.5 + 1.0e-3);
            int z = (int) Math.floor(center.z);
            if (solidAt(world, x, ownY, z, air)) return true;
            if (belowY != ownY && solidAt(world, x, belowY, z, air)) return true;
        }
        return false;
    }

    private static boolean solidAt(World world, int x, int y, int z, int air)
    {
        if (Sections.belowWorld(world, x, y, z)) return true; // the floor under the loaded sections is solid
        if (Sections.aboveWorld(world, x, y, z)) return false;
        int id = Sections.blockId(world, x, y, z);
        return id != air && id != 0;
    }

    /**
     * Draws one debug wireframe cube per block: green = world-supported, cyan = held only through
     * the cluster, red = falling.
     */
    public static void drawDebug(World world, BlockCluster cluster, Vector3d parentPos)
    {
        Quaterniond orientation = new Quaterniond(cluster.orientation);
        Vector3d center = new Vector3d();
        Matrix4d matrix = new Matrix4d();
        for (var entry : cluster.blocks.long2IntEntrySet())
        {
            long packed = entry.getLongKey();
            localCenter(packed, cluster.pivot, center);
            orientation.transform(center).add(parentPos);
            matrix.translation(center).rotate(orientation).scale(1.02);
            Vector3f color = cluster.falling ? COLOR_FALLING
                : hasWorldSupport(world, cluster, packed) ? COLOR_SUPPORTED : COLOR_ANCHORED;
            DebugUtils.add(world, DebugShape.Cube, matrix, color, DEBUG_SECONDS, DebugUtils.FLAG_NO_SOLID);
        }
    }

    /** Draws the pos1/pos2 selection box preview. */
    public static void drawSelection(World world, Vector3i a, Vector3i b, float seconds)
    {
        Vector3d min = new Vector3d(Math.min(a.x, b.x), Math.min(a.y, b.y), Math.min(a.z, b.z));
        Vector3d max = new Vector3d(Math.max(a.x, b.x) + 1.0, Math.max(a.y, b.y) + 1.0, Math.max(a.z, b.z) + 1.0);
        Matrix4d matrix = new Matrix4d()
            .translation((min.x + max.x) * 0.5, (min.y + max.y) * 0.5, (min.z + max.z) * 0.5)
            .scale(max.x - min.x + 0.05, max.y - min.y + 0.05, max.z - min.z + 0.05);
        DebugUtils.add(world, DebugShape.Cube, matrix, DebugUtils.COLOR_YELLOW, seconds, DebugUtils.FLAG_NO_SOLID);
    }

    // ------------------------------------------------------------------ internals

    /** World-space center of a block, given the current parent transform + orientation. */
    static Vector3d worldCenter(BlockCluster cluster, Vector3d parentPos, long packed, Vector3d out)
    {
        localCenter(packed, cluster.pivot, out);
        cluster.orientation.transform(out);
        return out.add(parentPos);
    }

    /** Child display-entity rotation: cluster orientation composed with the block's own grid rotation. */
    static Rotation3f childRotation(Quaternionf clusterOrientation, int rotationIndex)
    {
        RotationTuple tuple = RotationTuple.get(rotationIndex);
        // Vanilla block entities render a placed rotation (yaw,pitch,roll) as euler (pitch, yaw+PI, roll)
        // (see FallingBlock.generateFallingBlock) — fold the PI into the block-local quaternion so an
        // identity cluster orientation reproduces the vanilla mapping exactly.
        Quaternionf composed = new Quaternionf(clusterOrientation).mul(new Quaternionf().rotationYXZ(
            (float) (tuple.yaw().getRadians() + Math.PI),
            (float) tuple.pitch().getRadians(),
            (float) tuple.roll().getRadians()));
        Vector3f euler = composed.getEulerAnglesYXZ(new Vector3f());
        return new Rotation3f(euler.x, euler.y, euler.z);
    }

    private static Vector3d localCenter(long packed, Vector3d pivot, Vector3d out)
    {
        return out.set(
            BlockCluster.unpackX(packed) + 0.5 - pivot.x,
            BlockCluster.unpackY(packed) + 0.5 - pivot.y,
            BlockCluster.unpackZ(packed) + 0.5 - pivot.z);
    }

    /** Anchored invariant: parent entity position = origin + pivot. */
    private static Vector3d anchoredParentPos(BlockCluster cluster)
    {
        return new Vector3d(cluster.origin.x + cluster.pivot.x, cluster.origin.y + cluster.pivot.y,
            cluster.origin.z + cluster.pivot.z);
    }

    private static void setPivotToCentroid(BlockCluster cluster)
    {
        double sx = 0, sy = 0, sz = 0;
        int count = cluster.blocks.size();
        for (long packed : cluster.blocks.keySet())
        {
            sx += BlockCluster.unpackX(packed) + 0.5;
            sy += BlockCluster.unpackY(packed) + 0.5;
            sz += BlockCluster.unpackZ(packed) + 0.5;
        }
        cluster.pivot.set(sx / count, sy / count, sz / count);
    }

    private static void randomTumble(Vector3f angularVelocity, float tumble)
    {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        angularVelocity.set(
            (random.nextFloat() - 0.5f) * 2f * tumble,
            (random.nextFloat() - 0.5f) * 0.6f * tumble,
            (random.nextFloat() - 0.5f) * 2f * tumble);
    }

    private static Ref<EntityStore> spawnParent(Store<EntityStore> store, BlockCluster cluster, Vector3d position)
    {
        Holder<EntityStore> holder = EntityStore.REGISTRY.newHolder();
        holder.addComponent(BlockCluster.getComponentType(), cluster);
        holder.addComponent(TransformComponent.getComponentType(), new TransformComponent(position, Rotation3f.IDENTITY));
        holder.ensureComponent(UUIDComponent.getComponentType());
        return store.addEntity(holder, AddReason.SPAWN);
    }

    private static void spawnChildren(Store<EntityStore> store, BlockCluster cluster, Vector3d parentPos)
    {
        HitboxCollisionConfig hardConfig = null;
        if (cluster.hardCollision)
        {
            int index = HitboxCollisionConfig.getAssetMap().getIndexOrDefault("HardCollision", -1);
            if (index != -1) hardConfig = HitboxCollisionConfig.getAssetMap().getAsset(index);
        }
        Vector3d center = new Vector3d();
        for (var entry : cluster.blocks.long2IntEntrySet())
        {
            long packed = entry.getLongKey();
            int id = BlockCluster.valueId(entry.getIntValue());
            int rotationIndex = BlockCluster.valueRotation(entry.getIntValue());
            BlockType type = BlockType.getAssetMap().getAsset(id);
            if (type == null) continue;
            worldCenter(cluster, parentPos, packed, center);

            Holder<EntityStore> holder = EntityStore.REGISTRY.newHolder();
            holder.addComponent(BlockEntity.getComponentType(), new BlockEntity(type.getId()));
            holder.addComponent(TransformComponent.getComponentType(),
                new TransformComponent(new Vector3d(center), childRotation(cluster.orientation, rotationIndex)));
            holder.ensureComponent(UUIDComponent.getComponentType());
            BlockBoundingBoxes hitbox = BlockBoundingBoxes.getAssetMap().getAsset(type.getHitboxTypeIndex());
            if (hitbox != null)
            {
                Box box = new Box(hitbox.get(rotationIndex).getBoundingBox());
                box.offset(-0.5, -0.5, -0.5);
                holder.addComponent(BoundingBox.getComponentType(), new BoundingBox(box));
            }
            if (hardConfig != null)
                holder.addComponent(HitboxCollision.getComponentType(), new HitboxCollision(hardConfig));

            cluster.children.put(packed, store.addEntity(holder, AddReason.SPAWN));
        }
    }

    /** 6-connectivity flood fill over the cluster's own block map. */
    private static List<LongArrayList> components(BlockCluster cluster)
    {
        List<LongArrayList> result = new ArrayList<>();
        LongOpenHashSet visited = new LongOpenHashSet(cluster.blocks.size());
        for (long seed : cluster.blocks.keySet())
        {
            if (!visited.add(seed)) continue;
            LongArrayList component = new LongArrayList();
            LongArrayList stack = new LongArrayList();
            stack.push(seed);
            while (!stack.isEmpty())
            {
                long current = stack.popLong();
                component.add(current);
                int x = BlockCluster.unpackX(current);
                int y = BlockCluster.unpackY(current);
                int z = BlockCluster.unpackZ(current);
                pushNeighbour(cluster, visited, stack, x + 1, y, z);
                pushNeighbour(cluster, visited, stack, x - 1, y, z);
                pushNeighbour(cluster, visited, stack, x, y + 1, z);
                pushNeighbour(cluster, visited, stack, x, y - 1, z);
                pushNeighbour(cluster, visited, stack, x, y, z + 1);
                pushNeighbour(cluster, visited, stack, x, y, z - 1);
            }
            result.add(component);
        }
        return result;
    }

    private static void pushNeighbour(BlockCluster cluster, LongOpenHashSet visited, LongArrayList stack, int x, int y, int z)
    {
        long packed = BlockCluster.pack(x, y, z);
        if (cluster.blocks.containsKey(packed) && visited.add(packed)) stack.push(packed);
    }

    private static boolean isSupported(World world, BlockCluster cluster, LongArrayList component)
    {
        for (int i = 0; i < component.size(); i++)
            if (hasWorldSupport(world, cluster, component.getLong(i))) return true;
        return false;
    }

    /** Whether a solid NON-MEMBER block touches this cluster block from below or a side. */
    private static boolean hasWorldSupport(World world, BlockCluster cluster, long packed)
    {
        int air = BlockOps.airBlockId();
        int x = BlockCluster.unpackX(packed);
        int y = BlockCluster.unpackY(packed);
        int z = BlockCluster.unpackZ(packed);
        for (int[] dir : SUPPORT_DIRS)
        {
            int nx = x + dir[0];
            int ny = y + dir[1];
            int nz = z + dir[2];
            if (cluster.blocks.containsKey(BlockCluster.pack(nx, ny, nz))) continue;
            int wy = cluster.origin.y + ny;
            if (Sections.belowWorld(world, cluster.origin.x + nx, wy, cluster.origin.z + nz)) return true; // resting on the world's floor
            int id = Sections.blockId(world, cluster.origin.x + nx, wy, cluster.origin.z + nz);
            if (id != air && id != 0) return true;
        }
        return false;
    }

    /**
     * Moves a component out of an anchored cluster into a brand-new falling cluster entity
     * (its own parent, immediately lifted out of the grid).
     */
    private static void detach(World world, Store<EntityStore> store, BlockCluster source, LongArrayList component, float tumble)
    {
        BlockCluster piece = new BlockCluster();
        piece.origin.set(source.origin);
        piece.hardCollision = source.hardCollision;
        for (int i = 0; i < component.size(); i++)
        {
            long packed = component.getLong(i);
            piece.blocks.put(packed, source.blocks.remove(packed));
        }
        setPivotToCentroid(piece);
        Ref<EntityStore> parentRef = spawnParent(store, piece, anchoredParentPos(piece));
        ACTIVE.add(parentRef);
        lift(world, store, parentRef, piece, tumble);
    }

    private static void removeParent(Store<EntityStore> store, Ref<EntityStore> parentRef)
    {
        if (parentRef.isValid()) store.removeEntity(parentRef, RemoveReason.REMOVE);
        ACTIVE.remove(parentRef);
    }
}
