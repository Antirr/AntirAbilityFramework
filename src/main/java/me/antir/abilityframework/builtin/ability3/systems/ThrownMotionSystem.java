package me.antir.abilityframework.builtin.ability3.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.entity.Frozen;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageCause;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.TargetUtil;
import me.antir.abilityframework.builtin.ability3.component.Marker.ThrownMotion;
import me.antir.abilityframework.builtin.ability3.world.Sections;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.util.List;

/**
 * PROTOTYPE driver for our controlled throw ({@link ThrownMotion}). While an entity carries this
 * component it stays {@code Frozen} (engine physics off), and we own every aspect of the flight:
 * <ul>
 *   <li>integrate a trajectory of OUR choosing — {@code gravity} is a tunable field, so a low value
 *       gives the "small launch arc then near-straight cruise" the design wants (raw engine knockback
 *       can only do a symmetric parabola);</li>
 *   <li>face the entity along travel (and optionally spin it) so it looks thrown, not sliding;</li>
 *   <li>detect the block impact ourselves and apply throw damage on landing — predictable regardless of
 *       mob type (no per-mob knockback-resistance surprises).</li>
 * </ul>
 * On impact (or timeout) we unfreeze it so it drops to rest and can act again.
 */
public final class ThrownMotionSystem extends EntityTickingSystem<EntityStore>
{
    private static final double COLLATERAL_RADIUS = 2.0;
    private static int PHYSICAL_CAUSE = Integer.MIN_VALUE;

    @Nonnull
    @Override
    public Query<EntityStore> getQuery() {
        return Query.and(ThrownMotion.getComponentType());
    }

    @Override
    public void tick(float dt, int index, @Nonnull ArchetypeChunk<EntityStore> chunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        ThrownMotion motion = chunk.getComponent(index, ThrownMotion.getComponentType());
        if (motion == null) return;
        Ref<EntityStore> self = chunk.getReferenceTo(index);

        TransformComponent transform = store.getComponent(self, TransformComponent.getComponentType());
        if (transform == null) { end(self, commandBuffer); return; }

        // Player throw: the client + engine physics own the arc (a server setPosition on a player never
        // propagates), so we don't drive it. But we still OBSERVE the client-simulated motion (position
        // delta = velocity) to detect a block collision and apply the same impact damage + stop as a mob
        // throw — otherwise a thrown player just slides into a wall unharmed unless they tech out. A Stop
        // tech is handled in CancelThrow (removes this marker); a Slow tech sets drag → we end here.
        if (motion.clientDriven)
        {
            World world = store.getExternalData().getWorld();
            Vector3d pos = transform.getPosition();
            if (motion.lastPos == null) { motion.lastPos = new Vector3d(pos); motion.ticks++; return; }

            Vector3d delta = new Vector3d(pos).sub(motion.lastPos);
            motion.lastPos.set(pos);
            double horiz = Math.sqrt(delta.x * delta.x + delta.z * delta.z);
            double horizSpeed = dt > 1.0e-6 ? horiz / dt : 0.0;
            if (dt > 1.0e-6) motion.velocity.set(delta).div(dt); // observed velocity (the follow query reads this for its lead)
            if (horizSpeed > 3.0) motion.hasFlown = true;

            boolean wall = false;
            if (motion.hasFlown && horiz > 1.0e-4)
            {
                double inv = 1.0 / horiz, dx = delta.x * inv, dz = delta.z * inv;
                wall = isSolid(world, pos.x + dx * 0.6, pos.y + 0.2, pos.z + dz * 0.6)
                    || isSolid(world, pos.x + dx * 0.6, pos.y + 1.2, pos.z + dz * 0.6);
            }
            // Landed: flew, then slowed on solid ground → end (engine fall damage covers the drop; no wall-hit damage).
            boolean landed = motion.hasFlown && horizSpeed < 1.5 && isSolid(world, pos.x, pos.y - 0.2, pos.z);

            if (wall || landed || motion.ticks++ >= motion.maxTicks || motion.drag > 0.0f)
            {
                if (wall) dealImpact(store, commandBuffer, self, pos, motion);
                commandBuffer.tryRemoveComponent(self, ThrownMotion.getComponentType());
            }
            return;
        }

        // Keep it Frozen for the whole flight — the grip's OnEnd fires Freeze:false on the way out,
        // so re-ensure it here or the entity's own physics would wake up mid-throw and fight us.
        commandBuffer.ensureComponent(self, Frozen.getComponentType());

        // Integrate our own ballistic step (velocity in blocks/s, gravity in blocks/s²).
        motion.velocity.y -= motion.gravity * dt;

        // Throw-tech "slow": an entity teching out bleeds speed (drag > 0). Once the horizontal cruise
        // drops below endSpeed the flight ends softly and the entity is handed back to physics (no impact).
        boolean draggedToRest = false;
        if (motion.drag > 0.0f)
        {
            double keep = Math.max(0.0, 1.0 - motion.drag * dt);
            motion.velocity.mul(keep);
            double horiz = motion.velocity.x * motion.velocity.x + motion.velocity.z * motion.velocity.z;
            draggedToRest = horiz <= (double) motion.endSpeed * motion.endSpeed;
        }

        Vector3d pos = transform.getPosition();
        Vector3d next = new Vector3d(pos).fma(dt, motion.velocity);

        World world = store.getExternalData().getWorld();
        boolean impact = motion.ticks++ >= motion.maxTicks
            || draggedToRest
            || isSolid(world, next.x, next.y, next.z)          // feet / ground
            || isSolid(world, next.x, next.y + 1.0, next.z);   // body / wall

        if (!impact)
        {
            transform.setPosition(next);
            if (motion.faceVelocity || motion.spinPerSecond != 0.0f)
            {
                Rotation3f rot = transform.getRotation();
                if (motion.faceVelocity && (motion.velocity.x * motion.velocity.x + motion.velocity.z * motion.velocity.z) > 1.0e-6)
                    rot.setYaw((float) Math.atan2(-motion.velocity.x, -motion.velocity.z));
                if (motion.spinPerSecond != 0.0f)
                {
                    motion.spin += motion.spinPerSecond * dt;
                    rot.setPitch((float) Math.toRadians(motion.spin));
                }
            }
            return;
        }

        // Impact: damage the thrown entity and anything it landed on, then hand it back to physics.
        // A teched throw (CancelThrow) has zeroed impactDamage, so it lands harmlessly.
        dealImpact(store, commandBuffer, self, transform.getPosition(), motion);
        end(self, commandBuffer);
    }

    /** Impact damage to the thrown entity and anything in a small radius, attributed to the thrower. No-op if impactDamage is 0 (teched). */
    private static void dealImpact(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                   Ref<EntityStore> self, Vector3d pos, ThrownMotion motion)
    {
        int cause = physicalCause();
        if (cause < 0 || motion.impactDamage <= 0.0f || motion.thrower == null || !motion.thrower.isValid()) return;

        commandBuffer.invoke(self, new Damage(new Damage.EntitySource(motion.thrower), cause, motion.impactDamage));

        List<Ref<EntityStore>> nearby = TargetUtil.getAllEntitiesInSphere(pos, COLLATERAL_RADIUS, store);
        for (Ref<EntityStore> other : nearby)
        {
            if (other == null || !other.isValid() || other.equals(self) || other.equals(motion.thrower)) continue;
            commandBuffer.invoke(other, new Damage(new Damage.EntitySource(motion.thrower), cause, motion.impactDamage));
        }
    }

    /** Remove the driver state and unfreeze so the entity resumes normal physics. */
    private void end(Ref<EntityStore> self, CommandBuffer<EntityStore> commandBuffer)
    {
        commandBuffer.tryRemoveComponent(self, ThrownMotion.getComponentType());
        commandBuffer.tryRemoveComponent(self, Frozen.getComponentType());
    }

    private static boolean isSolid(World world, double x, double y, double z)
    {
        int bx = (int) Math.floor(x), by = (int) Math.floor(y), bz = (int) Math.floor(z);
        BlockType type = Sections.blockType(world, bx, by, bz);
        return type != null && type != BlockType.EMPTY;
    }

    private static int physicalCause()
    {
        if (PHYSICAL_CAUSE == Integer.MIN_VALUE) PHYSICAL_CAUSE = DamageCause.getAssetMap().getIndex("Physical");
        return PHYSICAL_CAUSE;
    }
}
