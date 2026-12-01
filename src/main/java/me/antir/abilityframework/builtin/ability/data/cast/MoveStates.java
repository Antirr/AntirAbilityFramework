package me.antir.abilityframework.builtin.ability.data.cast;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.MovementDirection;
import com.hypixel.hytale.protocol.MovementStates;
import com.hypixel.hytale.server.core.entity.movement.MovementStatesComponent;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.physics.component.Velocity;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * How an entity is moving, as a bit mask, and which way (derived from motion) as the engine's
 * nine-way {@link MovementDirection}.
 *
 * <ul>
 * <li>The {@code Moving.X} guard term and the {@code X} gesture door both read {@link #bits}, so the
 *     two can never disagree about what a state means.</li>
 * <li>Direction is not a state: it is derived once per press by {@link #derive}.</li>
 * </ul>
 */
public final class MoveStates
{
    /**
     * 31, not 32: {@link Gestures} tells a state track (mask key) from a button track (negated input
     * id) by sign, so the sign bit must stay unused.
     */
    private static final int MAX_BITS = 31;

    private static final Object2IntMap<String> IDS = new Object2IntOpenHashMap<>();
    private static final List<String> NAMES = new ArrayList<>();

    static
    {
        IDS.defaultReturnValue(-1);
    }

    // ======================== THE VOCABULARY ========================
    // Every replicated engine bool with a meaningful edge.
    public static final int SNEAKING = bit("Sneaking");
    public static final int SPRINTING = bit("Sprinting");
    public static final int WALKING = bit("Walking");
    public static final int RUNNING = bit("Running");
    /** Off the ground and not swimming or climbing (unlike raw {@code !onGround}). */
    public static final int AIRBORNE = bit("Airborne");
    /** Exact complement of {@link #AIRBORNE}: a gesture's state set has no negation. */
    public static final int GROUNDED = bit("Grounded");
    public static final int SWIMMING = bit("Swimming");
    public static final int CLIMBING = bit("Climbing");
    public static final int GLIDING = bit("Gliding");
    public static final int MOUNTED = bit("Mounted");
    public static final int JUMPING = bit("Jumping");
    /** Descending. Distinct from {@link #AIRBORNE}, which includes the rise. */
    public static final int FALLING = bit("Falling");
    /** Descending far enough that the engine expects it to hurt. */
    public static final int FALLING_FAR = bit("FallingFar");
    public static final int SLIDING = bit("Sliding");
    public static final int ROLLING = bit("Rolling");
    public static final int MANTLING = bit("Mantling");
    public static final int SITTING = bit("Sitting");
    public static final int SLEEPING = bit("Sleeping");
    public static final int FLYING = bit("Flying");
    public static final int IN_FLUID = bit("InFluid");
    public static final int IDLE = bit("Idle");

    private MoveStates() {}

    /** The bit for a name, minting one on first sight. Load time only; throws when bits run out. */
    public static synchronized int bit(String name)
    {
        int existing = IDS.getInt(name);
        if (existing >= 0) return 1 << existing;

        int index = NAMES.size();
        if (index >= MAX_BITS)
            throw new IllegalStateException("movement state bits exhausted (" + MAX_BITS + "): " + name);

        NAMES.add(name);
        IDS.put(name, index);
        return 1 << index;
    }

    /** The bit for a name without minting one, or 0, so a typo cannot burn a bit. */
    public static synchronized int indexOf(@Nullable String name)
    {
        if (name == null || name.isEmpty()) return 0;
        int index = IDS.getInt(name);
        return index < 0 ? 0 : 1 << index;
    }

    /** Debug spelling of a mask ({@code "Sneaking+Airborne"}). Allocates; diagnostics only. */
    public static synchronized String describe(int mask)
    {
        if (mask == 0) return "-";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < NAMES.size(); i++)
        {
            if ((mask & 1 << i) == 0) continue;
            if (out.length() > 0) out.append('+');
            out.append(NAMES.get(i));
        }
        return out.toString();
    }

    // ======================== READING ========================
    /** The entity's current movement bits; 0 without a {@link MovementStatesComponent}. */
    public static int bits(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref)
    {
        MovementStatesComponent component = access.getComponent(ref, MovementStatesComponent.getComponentType());
        MovementStates states = component != null ? component.getMovementStates() : null;
        if (states == null) return 0;

        int mask = 0;
        // Forced crouching folds into Sneaking: authors mean the posture.
        if (states.crouching || states.forcedCrouching) mask |= SNEAKING;
        if (states.sprinting) mask |= SPRINTING;
        if (states.walking) mask |= WALKING;
        if (states.running) mask |= RUNNING;
        if (states.climbing) mask |= CLIMBING;
        if (states.swimming) mask |= SWIMMING;
        if (states.gliding) mask |= GLIDING;
        if (states.mounting) mask |= MOUNTED;
        if (states.jumping) mask |= JUMPING;
        if (states.falling) mask |= FALLING;
        if (states.fallingFar) mask |= FALLING_FAR;
        if (states.sliding) mask |= SLIDING;
        if (states.rolling) mask |= ROLLING;
        if (states.mantling) mask |= MANTLING;
        if (states.sitting) mask |= SITTING;
        if (states.sleeping) mask |= SLEEPING;
        if (states.flying) mask |= FLYING;
        if (states.inFluid) mask |= IN_FLUID;
        if (states.idle) mask |= IDLE;

        if (!states.onGround && !states.climbing && !states.swimming) mask |= AIRBORNE;
        else mask |= GROUNDED;

        return mask;
    }

    // ======================== DIRECTION ========================
    /**
     * Horizontal speed (blocks/tick) below which the direction is {@link MovementDirection#None}.
     * Checked against both velocity vectors: client walking is about 0.15, standing jitter below 0.05.
     */
    private static final double MIN_SPEED = 0.08;
    private static final double MIN_FACING_SQ = 1.0e-9;
    /** {@code tan(22.5 deg)}: cardinal and diagonal sectors are equal in size. */
    private static final double DIAGONAL = 0.41421357;

    /**
     * Which way an entity is actually moving relative to its facing, as one of eight octants or
     * {@link MovementDirection#None}. Used for players too:
     *
     * <ul>
     * <li>The client only fills the sync field of the interaction it is running;
     *     {@code movementDirection} belongs to {@code MovementConditionInteraction}, so a Cast always
     *     receives {@code None} (which read as a backstep).</li>
     * <li>Client velocity first: a player's motion is written via {@code Velocity.setClient}, and the
     *     server vector reads a running player as still. NPCs fill the server vector.</li>
     * <li>Reports motion, not input: a player holding forward while sliding back reads {@code Back}.</li>
     * </ul>
     */
    public static MovementDirection derive(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref)
    {
        Velocity velocity = access.getComponent(ref, Velocity.getComponentType());
        if (velocity == null) return MovementDirection.None;

        // Horizontal only: falling is not a direction.
        Vector3d client = velocity.getClientVelocity();
        double vx = client.x;
        double vz = client.z;
        if (vx * vx + vz * vz < MIN_SPEED * MIN_SPEED)
        {
            vx = velocity.getX();
            vz = velocity.getZ();
            if (vx * vx + vz * vz < MIN_SPEED * MIN_SPEED) return MovementDirection.None;
        }

        Vector3d facing = facing(access, ref);
        if (facing == null) return MovementDirection.None;

        // Project into the entity's frame; right = forward x up (right-handed, Y-up). If left and
        // right ever read swapped in game, this is the line.
        double forward = vx * facing.x + vz * facing.z;
        double right = vx * -facing.z + vz * facing.x;

        return octant(forward, right);
    }

    /**
     * Horizontal facing, normalised. Head rotation first (the vector {@code Aim} steers by), body
     * transform as fallback.
     */
    @Nullable
    private static Vector3d facing(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref)
    {
        HeadRotation head = access.getComponent(ref, HeadRotation.getComponentType());
        if (head != null)
        {
            Vector3d look = new Vector3d(head.getDirection());
            look.y = 0.0;
            if (look.lengthSquared() >= MIN_FACING_SQ) return look.normalize();
        }

        TransformComponent transform = access.getComponent(ref, TransformComponent.getComponentType());
        if (transform == null) return null;

        float yaw = transform.getRotation().yaw();
        if (Float.isNaN(yaw)) return null;
        Vector3d out = new Vector3d(-Math.sin(yaw), 0.0, Math.cos(yaw));
        return out.lengthSquared() < MIN_FACING_SQ ? null : out.normalize();
    }

    private static MovementDirection octant(double forward, double right)
    {
        double af = Math.abs(forward);
        double ar = Math.abs(right);

        if (ar <= af * DIAGONAL) return forward > 0.0 ? MovementDirection.Forward : MovementDirection.Back;
        if (af <= ar * DIAGONAL) return right > 0.0 ? MovementDirection.Right : MovementDirection.Left;

        if (forward > 0.0) return right > 0.0 ? MovementDirection.ForwardRight : MovementDirection.ForwardLeft;
        return right > 0.0 ? MovementDirection.BackRight : MovementDirection.BackLeft;
    }
}
