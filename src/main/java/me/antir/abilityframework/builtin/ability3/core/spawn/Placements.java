package me.antir.abilityframework.builtin.ability3.core.spawn;

import com.hypixel.hytale.math.iterator.BlockIterator;
import com.hypixel.hytale.protocol.BlockMaterial;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.modules.debug.DebugUtils;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.physics.util.PhysicsMath;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.world.Sections;
import me.antir.abilityframework.builtin.ability3.debug.AbilityDebug;
import org.joml.Vector3d;

/**
 * The built-in placements: {@code Caster} (feet, optionally offset forward), {@code
 * LookPoint} (the point along the look ray, with a pierce budget), {@code FirstTarget}
 * (the first target's feet). Registered by {@link SpawnStrategies#bootstrap()}.
 */
public final class Placements
{
    public static final PlacementStrategy CASTER = new Caster();
    public static final PlacementStrategy LOOK_POINT = new LookPoint();
    public static final PlacementStrategy FIRST_TARGET = new FirstTarget();

    private Placements() {}

    /** The caster's feet, pushed {@code forwardDistance} blocks along their facing when set. */
    static final class Caster implements PlacementStrategy
    {
        @Override
        public Vector3d position(AbilityContext ctx, SpawnGeometry geometry)
        {
            TransformComponent transform = ctx.commandBuffer.getComponent(ctx.caster, TransformComponent.getComponentType());
            if (transform == null) return null;
            Vector3d position = new Vector3d(transform.getPosition());
            if (geometry.forwardDistance != 0.0f)
            {
                HeadRotation head = ctx.commandBuffer.getComponent(ctx.caster, HeadRotation.getComponentType());
                float yaw = head != null ? head.getRotation().yaw() : transform.getRotation().yaw();
                position.add(PhysicsMath.headingX(yaw) * geometry.forwardDistance, 0.0,
                        PhysicsMath.headingZ(yaw) * geometry.forwardDistance);
            }
            return position;
        }
    }

    /** The first target's feet; null when there is no usable target (the action decides what that means). */
    static final class FirstTarget implements PlacementStrategy
    {
        @Override
        public Vector3d position(AbilityContext ctx, SpawnGeometry geometry)
        {
            if (ctx.targetCount == 0) return null;
            TransformComponent transform = ctx.commandBuffer.getComponent(ctx.targets[0], TransformComponent.getComponentType());
            return transform != null ? new Vector3d(transform.getPosition()) : null;
        }
    }

    /**
     * The point {@code Range} blocks along the caster's look ray — no block required
     * (aiming at the sky places at full range). Solid blocks stop the ray early at the
     * last open point in front of them, except that up to {@code PierceBlocks} solid
     * blocks (total along the ray) may be passed through: with a budget of 2, walls at
     * 6+7 still allow the full-range point; 6+7+8 stops at 5/6 (the run is never
     * entered partially — the last open point precedes it); 6+7 then 10 stops at 9/10.
     * Falls back to the caster's feet when the caster has no transform/head.
     */
    static final class LookPoint implements PlacementStrategy
    {
        @Override
        public Vector3d position(AbilityContext ctx, SpawnGeometry geometry)
        {
            Vector3d point = lookPoint(ctx, geometry);
            // Caster has no transform/head (shouldn't happen): fall back to the feet.
            return point != null ? point : CASTER.position(ctx, geometry);
        }

        private static Vector3d lookPoint(AbilityContext ctx, SpawnGeometry geometry)
        {
            TransformComponent transform = ctx.commandBuffer.getComponent(ctx.caster, TransformComponent.getComponentType());
            HeadRotation head = ctx.commandBuffer.getComponent(ctx.caster, HeadRotation.getComponentType());
            if (transform == null || head == null) return null;

            Vector3d eye = new Vector3d(transform.getPosition());
            ModelComponent model = ctx.commandBuffer.getComponent(ctx.caster, ModelComponent.getComponentType());
            if (model != null) eye.add(0.0, model.getModel().getEyeHeight(ctx.caster, ctx.commandBuffer), 0.0);
            Vector3d dir = new Vector3d(head.getDirection());
            if (dir.lengthSquared() < 1.0e-9) return null;

            dir.normalize();

            int budget = Math.max(0, geometry.pierceBudget);
            double[] state = {0.0, eye.x, eye.y, eye.z, 0.0, 0.0, 0.0, 0.0, 0.0};
            Vector3d result = marchLookRay(ctx.world, eye, dir, geometry.range, budget, state);
            if (AbilityDebug.enabled())
            {
                AbilityDebug.line(ctx.world, eye, result, DebugUtils.COLOR_YELLOW);
                AbilityDebug.marker(ctx.world, result, DebugUtils.COLOR_YELLOW);
                PlayerRef player = ctx.commandBuffer.getComponent(ctx.caster, PlayerRef.getComponentType());
                if (player != null)
                {
                    String stopped = state[8] != 0.0 ? String.format(", stopped by solid (%d, %d, %d) [budget %d, %d pierced]",
                            (int) state[5], (int) state[6], (int) state[7], budget, (int) state[0])
                            : ", clear to full range";
                    player.sendMessage(Message.raw(String.format("[aaf] LookPoint: %.1f/%.1f blocks%s", result.distance(eye), geometry.range, stopped)));
                    if (state[8] != 0.0)
                        AbilityDebug.marker(ctx.world, new Vector3d(state[5] + 0.5, state[6] + 0.5, state[7] + 0.5), DebugUtils.COLOR_RED);
                }
            }
            return result;
        }

        /**
         * Voxel-walks the ray, spending {@code budget} on solid blocks; returns the placement
         * point. {@code state}: [0] crossed solids, [1..3] last open point (exit of the last
         * air voxel), [4] have-open flag, [5..7] the solid voxel that stopped the ray, [8]
         * stopped flag — the diagnostics /aaf debug reports.
         */
        private static Vector3d marchLookRay(World world, Vector3d eye, Vector3d dir, float range, int budget, double[] state)
        {
            boolean reachedEnd = BlockIterator.iterate(eye.x, eye.y, eye.z, dir.x, dir.y, dir.z, range,
                (bx, by, bz, px, py, pz, qx, qy, qz) ->
                {
                    if (isSolid(world, bx, by, bz))
                    {
                        if (state[0] + 1.0 > budget)
                        {
                            state[5] = bx;
                            state[6] = by;
                            state[7] = bz;
                            state[8] = 1.0;
                            return false; // place at the last open point recorded before this run
                        }
                        state[0]++;
                        return true;
                    }
                    // Open voxel: its exit point (right at the next face) is the placement candidate.
                    state[1] = bx + qx;
                    state[2] = by + qy;
                    state[3] = bz + qz;
                    state[4] = 1.0;
                    return true;
                });
            if (reachedEnd) return new Vector3d(dir).mul(range).add(eye);
            if (state[4] == 0.0) return new Vector3d(eye); // eye itself is inside a wall

            // Pull back a hair so the point sits in the open voxel, not on the wall face.
            return new Vector3d(state[1], state[2], state[3]).fma(-0.05, dir);
        }

        private static boolean isSolid(World world, int x, int y, int z)
        {
            // unloaded section: blockType is null → treat as open rather than walling off the cast
            BlockType blockType = Sections.blockType(world, x, y, z);
            return blockType != null && blockType.getMaterial() == BlockMaterial.Solid;
        }
    }
}
