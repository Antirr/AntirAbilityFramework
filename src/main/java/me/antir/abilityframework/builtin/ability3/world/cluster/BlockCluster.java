package me.antir.abilityframework.builtin.ability3.world.cluster;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3i;

/**
 * A rigid group of blocks lifted out of the world grid onto ONE parent entity. The parent is
 * invisible and authoritative: it owns the block map (local cell → block id + rotation) and the
 * rigid-body state; each block is rendered by a child {@code BlockEntity} (the engine's one-block
 * display entity, which accepts a free {@code Rotation3f}) driven every tick from the parent
 * transform — child position = parentPos + R·(local + 0.5 − pivot), child rotation = cluster
 * orientation composed with the block's own grid rotation. Same rotation on every child + rigidly
 * transformed centers IS the exact rigid transform of the whole cluster, so it tumbles as one body.
 *
 * <p>Two states: <b>anchored</b> (grid-aligned at {@link #origin}, identity orientation — the
 * connectivity/split rules operate here) and <b>falling</b> (gravity + tumble integration in
 * {@link BlockClusterSystem}; on ground contact the orientation quantizes to the nearest 90° grid
 * rotation and the blocks re-bake into the world). Transient component — clusters do not persist
 * across restarts (use /aaf cluster clear before shutdown; see Clusters).
 */
public class BlockCluster implements Component<EntityStore>
{
    /** Local coordinates pack into 21 bits per axis with this bias (locals stay ≥0 in practice). */
    private static final int PACK_OFFSET = 1 << 20;
    private static final long PACK_MASK = (1L << 21) - 1;

    /** Block-map value layout: rotationIndex (6 bits) above the block-type asset index. */
    private static final int ROTATION_SHIFT = 24;
    private static final int ID_MASK = (1 << ROTATION_SHIFT) - 1;

    /** packed local cell → (rotationIndex << 24 | blockTypeIndex). */
    final Long2IntOpenHashMap blocks = new Long2IntOpenHashMap();
    /** packed local cell → child display entity. */
    final Long2ObjectOpenHashMap<Ref<EntityStore>> children = new Long2ObjectOpenHashMap<>();

    /** World cell of local (0,0,0) at creation — the grid anchor while not falling. */
    final Vector3i origin = new Vector3i();
    /** Local-space rotation pivot (maps to the parent entity position): centroid of block centers. */
    final Vector3d pivot = new Vector3d();

    boolean falling;
    /** Give fall-time child entities the HardCollision config (players collide/stand on them). */
    boolean hardCollision = true;
    /** A member left the set this tick — re-run the support/split check next tick (grid write landed). */
    boolean pendingSplit;
    final Vector3d velocity = new Vector3d();
    /** World-space angular velocity (rad/s) driving the tumble while falling. */
    final Vector3f angularVelocity = new Vector3f();
    final Quaternionf orientation = new Quaternionf();

    public static ComponentType<EntityStore, BlockCluster> getComponentType() {
        return AbilitiesModule.getBlockClusterType();
    }

    public boolean isFalling() {
        return falling;
    }

    public int size() {
        return blocks.size();
    }

    static long pack(int x, int y, int z)
    {
        return ((long) (x + PACK_OFFSET) << 42)
            | ((long) (y + PACK_OFFSET) << 21)
            | (z + PACK_OFFSET);
    }

    static int unpackX(long packed) {
        return (int) ((packed >>> 42) & PACK_MASK) - PACK_OFFSET;
    }

    static int unpackY(long packed) {
        return (int) ((packed >>> 21) & PACK_MASK) - PACK_OFFSET;
    }

    static int unpackZ(long packed) {
        return (int) (packed & PACK_MASK) - PACK_OFFSET;
    }

    static int packValue(int blockId, int rotationIndex) {
        return (rotationIndex << ROTATION_SHIFT) | (blockId & ID_MASK);
    }

    static int valueId(int value) {
        return value & ID_MASK;
    }

    static int valueRotation(int value) {
        return value >>> ROTATION_SHIFT;
    }

    @Override
    public Component<EntityStore> clone()
    {
        BlockCluster copy = new BlockCluster();
        copy.blocks.putAll(blocks);
        copy.children.putAll(children);
        copy.origin.set(origin);
        copy.pivot.set(pivot);
        copy.falling = falling;
        copy.hardCollision = hardCollision;
        copy.pendingSplit = pendingSplit;
        copy.velocity.set(velocity);
        copy.angularVelocity.set(angularVelocity);
        copy.orientation.set(orientation);
        return copy;
    }
}
