package me.antir.abilityframework.builtin.ability3.core.action.world;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.protocol.BlockMaterial;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.SetBlockSettings;
import com.hypixel.hytale.server.core.universe.world.World;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ProjectileBehavior;
import me.antir.abilityframework.builtin.ability3.core.shape.Aabb;
import me.antir.abilityframework.builtin.ability3.core.shape.SphereShape;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.core.shape.Shape;
import me.antir.abilityframework.builtin.ability3.core.shape.ShapeBlocks;
import me.antir.abilityframework.builtin.ability3.core.shape.ShapeValue;
import me.antir.abilityframework.builtin.ability3.debug.AbilityDebug;
import me.antir.abilityframework.builtin.ability3.world.BlockBatch;
import me.antir.abilityframework.builtin.ability3.world.BlockGuard;
import me.antir.abilityframework.builtin.ability3.world.BlockOps;
import com.hypixel.hytale.server.core.modules.debug.DebugUtils;
import org.joml.Vector3d;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Destroys blocks in a shape around ctx.self (design doc 8.7): center-out iteration,
 * unbreakable/blacklist filtering, MaxBlocksPerPulse capping — oversized shapes
 * auto-spread across ticks (via the construct's Sequencer when present so suspension
 * pauses the spread, else the global wheel). Blocks are removed silently (no loot).
 * Oriented views (Velocity/RandomYaw) are cached per quantized orientation, so a
 * straight-flying projectile voxelizes once and every later pulse is a map hit.
 *
 * <pre>{ "Type": "DestroyBlocks", "Shape": { "Type": "Sphere", "Radius": 2.0 },
 *   "Blacklist": ["Bedrock"], "MaxBlocksPerPulse": 96 }</pre>
 */
public class DestroyBlocksAction implements Action
{
    public enum Orient
    {
        /** Shape axes = world axes (the default). */
        World,
        /**
         * Shape axes follow the construct's flight: local +Z = velocity direction,
         * +X/+Y rolled around it by the projectile's spawn-time roll. A horizontal
         * slash box becomes vertical at 90° roll, diagonal in between. Falls back to
         * World when the construct has no velocity.
         */
        Velocity;

        public static final com.hypixel.hytale.codec.codecs.EnumCodec<Orient> CODEC =
            new com.hypixel.hytale.codec.codecs.EnumCodec<>(Orient.class);
    }

    public static final BuilderCodec<DestroyBlocksAction> CODEC = BuilderCodec.builder(DestroyBlocksAction.class, DestroyBlocksAction::new)
        .append(new KeyedCodec<>("Shape", ShapeValue.CODEC, true), (a, v) -> a.shape = v, a -> a.shape).add()
        .append(new KeyedCodec<>("Orient", Orient.CODEC), (a, v) -> a.orient = v, a -> a.orient)
        .documentation("Velocity orients the shape to the construct's flight direction + roll (slashes cut along their travel).").add()
        .append(new KeyedCodec<>("MaxBlocksPerPulse", ScaledFloat.CODEC), (a, v) -> a.maxBlocksPerPulse = v, a -> a.maxBlocksPerPulse)
        .documentation("0 = everything in one pulse; otherwise the remainder spreads across following ticks.").add()
        .append(new KeyedCodec<>("Blacklist", Codec.STRING_ARRAY), (a, v) -> a.blacklist = v, a -> a.blacklist)
        .documentation("Block type ids never destroyed.").add()
        .append(new KeyedCodec<>("IncludeUnbreakable", Codec.BOOLEAN), (a, v) -> a.includeUnbreakable = v, a -> a.includeUnbreakable)
        .documentation("Also destroy SOLID blocks with no gathering data — bedrock and technical blocks (default false). "
            + "Insubstantial blocks (grass, flowers, torches, crops) are destroyed either way: they have no gathering "
            + "because nothing mines them, and leaving them behind turns a crater into a crater with a lawn over it.").add()
        .append(new KeyedCodec<>("YOffset", ScaledFloat.CODEC), (a, v) -> a.yOffset = v, a -> a.yOffset).add()
        .append(new KeyedCodec<>("RandomOffset", ScaledFloat.CODEC), (a, v) -> a.randomOffset = v, a -> a.randomOffset)
        .documentation("Displace the shape to a uniform random point within this horizontal radius of ctx.self " + "(Blade Shrine's roaming cuts); 0 = centered.").add()
        .append(new KeyedCodec<>("RandomYaw", Codec.BOOLEAN), (a, v) -> a.randomYaw = v, a -> a.randomYaw)
        .documentation("Voxelize the shape at a random yaw + roll per execution (seeded cast RNG).").add()
        .append(new KeyedCodec<>("MaxDepthBelow", ScaledFloat.CODEC), (a, v) -> a.maxDepthBelow = v, a -> a.maxDepthBelow)
        .documentation("Never destroy blocks more than this far below ctx.self (limited downward destruction); 0 = unlimited.").add()
        .append(new KeyedCodec<>("SendParticles", Codec.BOOLEAN), (a, v) -> a.sendParticles = v, a -> a.sendParticles)
        .documentation("Per-block break particle (a per-block client packet). Default true; set false for heavy destruction (dismantle, void burst, push orb, pull orb) to clear far more per tick.").add()
        .append(new KeyedCodec<>("DeferLighting", Codec.BOOLEAN), (a, v) -> a.deferLighting = v, a -> a.deferLighting)
        .documentation("Skip per-block relight and invalidate each touched chunk once instead. Default false; set true alongside SendParticles:false for heavy destruction.").add()
        .append(new KeyedCodec<>("RemoveFluids", Codec.BOOLEAN), (a, v) -> a.removeFluids = v, a -> a.removeFluids)
        .documentation("Also clear any fluid (water/lava/…) in each visited cell — fluids are a grid separate from solid blocks, so a normal destroy leaves them untouched. Set true to carve through/drain water as well.").add()
        .build();

    private ShapeValue shape = ShapeValue.of(new SphereShape(2.0f));
    private Orient orient = Orient.World;
    private ScaledFloat maxBlocksPerPulse = ScaledFloat.of(0);
    private String[] blacklist = new String[0];
    private boolean includeUnbreakable;
    private ScaledFloat yOffset = ScaledFloat.of(0.0f);
    private ScaledFloat randomOffset = ScaledFloat.of(0.0f);
    private boolean randomYaw;
    private ScaledFloat maxDepthBelow = ScaledFloat.of(0.0f);
    private boolean sendParticles = true;
    private boolean deferLighting;
    private boolean removeFluids;
    private transient Set<String> blacklistSet;

    @Override
    public void link(LinkContext ctx)
    {
        shape.resolve(ctx, "Shape", true);
        maxBlocksPerPulse.resolve(ctx, "MaxBlocksPerPulse");
        yOffset.resolve(ctx, "YOffset");
        randomOffset.resolve(ctx, "RandomOffset");
        maxDepthBelow.resolve(ctx, "MaxDepthBelow");
        blacklistSet = new HashSet<>();
        for (String id : blacklist)
            blacklistSet.add(id);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        Shape resolved = shape.get(ctx);
        if (resolved == null) return;

        Vector3d position;
        if (ctx.originOverride != null) position = ctx.originOverride;
        else
        {
            TransformComponent transform = ctx.commandBuffer.getComponent(ctx.self, TransformComponent.getComponentType());
            if (transform == null) return;
            position = transform.getPosition();
        }
        int baseX = (int) Math.floor(position.x);
        int baseY = (int) Math.floor(position.y + yOffset.value(ctx));
        int baseZ = (int) Math.floor(position.z);
        float randomOffsetV = randomOffset.value(ctx);
        if (randomOffsetV > 0.0f)
        {
            double angle = ctx.rng.nextFloat() * Math.PI * 2.0;
            double distance = Math.sqrt(ctx.rng.nextFloat()) * randomOffsetV;
            baseX += (int) Math.round(Math.cos(angle) * distance);
            baseZ += (int) Math.round(Math.sin(angle) * distance);
        }

        ShapeBlocks blocks = null;
        if (orient == Orient.Velocity) blocks = velocityOrientedBlocks(ctx, resolved);
        else if (randomYaw)
        {
            double yaw = ctx.rng.nextFloat() * Math.PI * 2.0;
            blocks = orientedBlocks(resolved, new Vector3d(Math.sin(yaw), 0.0, Math.cos(yaw)), ctx.rng.nextFloat() * 360.0);
        }
        if (blocks == null) blocks = resolved.blocks();

        float maxDepthBelowV = maxDepthBelow.value(ctx);
        int minY = maxDepthBelowV > 0.0f ? (int) Math.floor(position.y - maxDepthBelowV) : Integer.MIN_VALUE;
        // Heavy destruction skips the per-block break-particle packet (and the filler-set for
        // air); the block-state change is still batched per section by the engine.
        int settings = sendParticles ? SetBlockSettings.NONE
            : (SetBlockSettings.NO_SEND_PARTICLES | SetBlockSettings.NO_SET_FILLER);
        // One guard for the whole (possibly multi-tick) destruction: the world config and the
        // policy list are snapshotted here rather than re-read per block. ctx.self is named as the
        // ACTOR — a construct carves around itself, wherever its flight has taken it, and that is
        // the position a region/containment policy has to judge, not the caster's.
        BlockGuard guard = BlockGuard.of(ctx.world, ctx.caster, ctx.self);
        Pulse pulse = new Pulse(ctx.world, blocks, baseX, baseY, baseZ, (int) Math.round(maxBlocksPerPulse.value(ctx)), blacklistSet,
            includeUnbreakable, minY, settings, deferLighting, removeFluids, guard);
        if (pulse.run()) PulseContinuation.schedule(ctx, pulse::run);
    }

    // ---- oriented-voxelization cache ----------------------------------------------------------
    // An oriented shape re-voxelizes an O(volume) contains() sweep on EVERY pulse; a straight-
    // flying projectile produces the same orientation each pulse and a volley spans a handful, so
    // the baked views are cached per quantized orientation. Steps are ~1.4° yaw/pitch, ~2.8° roll
    // (invisible at block resolution); the snapped angles rebuild the basis, so one key = one
    // exact geometry. Action instances are flyweights executing on several world threads, hence
    // the concurrent map; the block-count cap bounds memory when keys churn (RandomYaw on a big
    // shape) — overflow clears the cache and it re-warms.
    private static final int YAW_STEPS = 256;
    private static final int PITCH_STEPS = 128;
    private static final int ROLL_STEPS = 128;
    /** Total packed ints held across the cache (~4 MB) before it is cleared. */
    private static final int MAX_CACHED_BLOCKS = 1 << 20;

    /** Shape identity is part of the key: a smart-field shape may differ between executions. */
    private record OrientKey(Shape shape, int angles) {}

    private final transient ConcurrentHashMap<OrientKey, ShapeBlocks> orientedCache = new ConcurrentHashMap<>();
    private final transient AtomicInteger orientedCacheBlocks = new AtomicInteger();

    /**
     * Voxelizes the shape rotated into the construct's flight frame (+Z = velocity,
     * +X/+Y rolled by the projectile's spawn roll), center-out sorted like the baked
     * view. Null when there is no flight direction to orient by.
     */
    private ShapeBlocks velocityOrientedBlocks(AbilityContext ctx, Shape shape)
    {
        ProjectileBehavior projectile = ctx.commandBuffer.getComponent(ctx.self, ProjectileBehavior.componentType());
        if (projectile == null || projectile.velocity.lengthSquared() < 1.0e-9) return null;

        return orientedBlocks(shape, new Vector3d(projectile.velocity).normalize(), projectile.rollDegrees);
    }

    /** The cached oriented view for the quantized (forward, roll) orientation; bakes on miss. */
    private ShapeBlocks orientedBlocks(Shape shape, Vector3d forward, double rollDegrees)
    {
        double yaw = Math.atan2(forward.x, forward.z);
        double pitch = Math.asin(Math.min(1.0, Math.max(-1.0, forward.y)));
        int yawQ = Math.floorMod((int) Math.round(yaw * YAW_STEPS / (Math.PI * 2.0)), YAW_STEPS);
        int pitchQ = Math.min(PITCH_STEPS - 1, Math.max(0, (int) Math.round((pitch / Math.PI + 0.5) * (PITCH_STEPS - 1))));
        int rollQ = Math.floorMod((int) Math.round(rollDegrees * ROLL_STEPS / 360.0), ROLL_STEPS);
        OrientKey key = new OrientKey(shape, (yawQ << 16) | (pitchQ << 8) | rollQ);

        ShapeBlocks cached = orientedCache.get(key);
        if (cached != null) return cached;

        double snappedYaw = yawQ * (Math.PI * 2.0) / YAW_STEPS;
        double snappedPitch = (pitchQ / (double) (PITCH_STEPS - 1) - 0.5) * Math.PI;
        double cosPitch = Math.cos(snappedPitch);
        Vector3d snappedForward = new Vector3d(cosPitch * Math.sin(snappedYaw), Math.sin(snappedPitch),
            cosPitch * Math.cos(snappedYaw));
        // Baked outside any map lock (a bake can be milliseconds); a racing double-bake is
        // idempotent and the loser's array is simply dropped.
        ShapeBlocks baked = voxelizeOriented(shape, snappedForward, rollQ * 360.0 / ROLL_STEPS);
        ShapeBlocks winner = orientedCache.putIfAbsent(key, baked);
        if (winner != null) return winner;
        if (orientedCacheBlocks.addAndGet(baked.count()) > MAX_CACHED_BLOCKS)
        {
            orientedCache.clear();
            orientedCacheBlocks.set(0);
        }
        return baked;
    }

    /** Voxelizes the shape rotated so local +Z = {@code forward}, +X/+Y rolled around it. */
    private static ShapeBlocks voxelizeOriented(Shape shape, Vector3d forward, double rollDegrees)
    {
        Vector3d upRef = Math.abs(forward.y) > 0.99 ? new Vector3d(1.0, 0.0, 0.0) : new Vector3d(0.0, 1.0, 0.0);
        Vector3d up0 = new Vector3d(upRef).fma(-upRef.dot(forward), forward).normalize();
        Vector3d right0 = new Vector3d(up0).cross(forward).normalize();
        double roll = Math.toRadians(rollDegrees);
        double cos = Math.cos(roll);
        double sin = Math.sin(roll);
        Vector3d right = new Vector3d(right0).mul(cos).fma(sin, up0);
        Vector3d up = new Vector3d(up0).mul(cos).fma(-sin, right0);

        // Tight world-space bounds: rotate the shape's LOCAL AABB instead of sweeping the whole
        // bounding-sphere cube — a 9x1x3 slash box scans a few hundred cells instead of 11^3.
        Aabb local = new Aabb();
        shape.worldAABB(0.0, 0.0, 0.0, local);
        double ex = Math.max(-local.minX, local.maxX);
        double ey = Math.max(-local.minY, local.maxY);
        double ez = Math.max(-local.minZ, local.maxZ);
        // The bounding sphere is rotation-invariant, so it caps each axis: the rotated-AABB
        // estimate overshoots it for isotropic shapes (basis column sums reach sqrt(3)).
        double sphere = shape.boundingRadius();
        int bx = axisBound(ex, ey, ez, right.x, up.x, forward.x, sphere);
        int by = axisBound(ex, ey, ez, right.y, up.y, forward.y, sphere);
        int bz = axisBound(ex, ey, ez, right.z, up.z, forward.z, sphere);

        long[] entries = new long[(2 * bx + 1) * (2 * by + 1) * (2 * bz + 1)];
        int n = 0;
        for (int x = -bx; x <= bx; x++)
        {
            for (int y = -by; y <= by; y++)
            {
                for (int z = -bz; z <= bz; z++)
                {
                    double lx = x * right.x + y * right.y + z * right.z;
                    double ly = x * up.x + y * up.y + z * up.z;
                    double lz = x * forward.x + y * forward.y + z * forward.z;
                    if (!shape.contains(lx, ly, lz)) continue;

                    // Squared distance keeps the center-out order and skips the sqrt.
                    int distBits = Float.floatToIntBits((float) (x * x + y * y + z * z));
                    entries[n++] = ((long) distBits << 32) | (ShapeBlocks.pack(x, y, z) & 0xFFFFFFFFL);
                }
            }
        }
        java.util.Arrays.sort(entries, 0, n);
        int[] packed = new int[n];
        for (int i = 0; i < n; i++) packed[i] = (int) entries[i];
        return new ShapeBlocks(packed, 0, n);
    }

    /** World half-extent of the rotated local box along one world axis, clamped like the old cube. */
    private static int axisBound(double ex, double ey, double ez, double rightC, double upC, double forwardC, double sphere)
    {
        double extent = ex * Math.abs(rightC) + ey * Math.abs(upC) + ez * Math.abs(forwardC);
        return (int) Math.min(64, Math.ceil(Math.min(extent, sphere)));
    }

    /** One resumable shaped destruction; run() returns true while blocks remain. */
    private static final class Pulse
    {
        /** Cap on /aaf debug markers a single (possibly multi-tick) destruction draws, so the cube can't spam thousands. */
        private static final int MAX_DEBUG_MARKERS = 256;

        private final World world;
        private final BlockBatch batch;
        private final ShapeBlocks blocks;
        private final int baseX;
        private final int baseY;
        private final int baseZ;
        private final int perPulse;
        private final Set<String> blacklist;
        private final boolean includeUnbreakable;
        private final int minY;
        private final boolean removeFluids;
        private int index;
        private int debugDrawn;

        Pulse(World world, ShapeBlocks blocks, int baseX, int baseY, int baseZ, int perPulse, Set<String> blacklist,
              boolean includeUnbreakable, int minY, int settings, boolean deferLighting, boolean removeFluids,
              BlockGuard guard)
        {
            this.world = world;
            this.batch = new BlockBatch(world, settings, deferLighting).guardedBy(guard);
            this.blocks = blocks;
            this.baseX = baseX;
            this.baseY = baseY;
            this.baseZ = baseZ;
            this.perPulse = perPulse;
            this.blacklist = blacklist;
            this.includeUnbreakable = includeUnbreakable;
            this.minY = minY;
            this.removeFluids = removeFluids;
            this.index = blocks.start();
        }

        boolean run()
        {
            int airId = BlockOps.airBlockId();
            BlockType airType = BlockType.getAssetMap().getAsset(airId);
            if (airType == null) return false;

            int destroyed = 0;
            boolean more = false;
            int[] packed = blocks.packed();
            while (index < blocks.end())
            {
                if (perPulse > 0 && destroyed >= perPulse) { more = true; break; }

                int offset = packed[index++];
                int x = baseX + ShapeBlocks.unpackX(offset);
                int y = baseY + ShapeBlocks.unpackY(offset);
                int z = baseZ + ShapeBlocks.unpackZ(offset);
                if (y < minY) continue;
                // Fluids are a grid separate from solid blocks: clear the cell's fluid regardless of
                // whether a solid block is present here, so water-only cells still drain.
                if (removeFluids) batch.clearFluid(x, y, z);
                int blockId = batch.blockId(x, y, z);
                if (blockId == Integer.MIN_VALUE || blockId == airId) continue;

                BlockType type = BlockType.getAssetMap().getAsset(blockId);
                if (type == null) continue;
                // "No gathering data" means bedrock and technical blocks — and it USED to mean grass,
                // flowers, torches and crops too, which is why a carve came out as a crater with the
                // lawn still standing over it. Those have no gathering because nothing mines them,
                // not because nothing may remove them. Asked of SOLID blocks only: an insubstantial
                // block is scenery, and scenery inside a destruction volume goes.
                if (!includeUnbreakable && type.getGathering() == null
                    && type.getMaterial() == BlockMaterial.Solid) continue;
                if (!blacklist.isEmpty() && type.getId() != null && blacklist.contains(type.getId()))
                    continue;

                batch.set(x, y, z, airId, airType, 0);
                destroyed++;
                if (AbilityDebug.enabled() && debugDrawn < MAX_DEBUG_MARKERS)
                {
                    AbilityDebug.marker(world, new Vector3d(x + 0.5, y + 0.5, z + 0.5), DebugUtils.COLOR_YELLOW);
                    debugDrawn++;
                }
            }
            // One batched write per pulse (skips per-block particles + relight per the flags).
            batch.flush();
            return more;
        }
    }
}
