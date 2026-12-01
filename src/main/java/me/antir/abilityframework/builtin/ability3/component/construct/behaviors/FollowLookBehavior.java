package me.antir.abilityframework.builtin.ability3.component.construct.behaviors;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.vector.Transform;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.TargetUtil;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import org.joml.Vector3d;

/**
 * Owner-look anchoring (Pull Orb's control mode): while the construct's AbilityData flag
 * is set (held control), the construct glides toward a point {@code Distance} blocks
 * along the owner's look — it moves with the eyes and trails slightly behind
 * (exponential smoothing). Releasing while sweeping fast flings the orb: if the orb was
 * moving faster than {@code LaunchSpeed} when the flag dropped, it keeps drifting in
 * that direction at {@code DriftSpeed} until controlled again:
 * <pre>{"Type": "FollowLook", "Distance": 10.0, "Smoothing": 6.0,
 *  "LaunchSpeed": 8.0, "DriftSpeed": 5.0}</pre>
 *
 * <p>Control is an ENTITY REFERENCE, not a construct-local flag: the orb follows while the
 * owner's {@link AbilityData} holds this construct under the {@code DataKey} ref slot
 * ("Controlled" by default) — Grab {@code CaptureRef}s the orb onto the caster, Release/Launch
 * {@code ConsumeRef} it away. Launched constructs (carrying ProjectileBehavior) are never steered
 * — the projectile's own motion owns them. Each behavior is cloned per construct (its own
 * component), so the velocity/drift state here is per-orb.
 */
public class FollowLookBehavior implements ConstructBehavior
{
    public static final BuilderCodec<FollowLookBehavior> CODEC = BuilderCodec.builder(FollowLookBehavior.class, FollowLookBehavior::new)
        .<Float>append(new KeyedCodec<>("Distance", Codec.FLOAT), (b, v) -> b.distance = v, b -> b.distance)
        .documentation("How far along the owner's look the anchor point sits.")
        .add()
        .<Float>append(new KeyedCodec<>("Smoothing", Codec.FLOAT), (b, v) -> b.smoothing = v, b -> b.smoothing)
        .documentation("Approach rate per second; higher snaps tighter, lower trails further. 0 = hard snap.")
        .add()
        .<Float>append(new KeyedCodec<>("LaunchSpeed", Codec.FLOAT), (b, v) -> b.launchSpeed = v, b -> b.launchSpeed)
        .documentation("Release while the orb moves faster than this (blocks/s) flings it; 0 disables.")
        .add()
        .<Float>append(new KeyedCodec<>("DriftSpeed", Codec.FLOAT), (b, v) -> b.driftSpeed = v, b -> b.driftSpeed)
        .documentation("Continuous drift speed (blocks/s) after a fling, until controlled again.")
        .add()
        .append(new KeyedCodec<>("DataKey", Codec.STRING), (b, v) -> b.dataKey = v, b -> b.dataKey)
        .documentation("The owner's AbilityData ref slot that must hold this construct for the follow to arm.")
        .add()
        .append(new KeyedCodec<>("DistanceData", Codec.STRING), (b, v) -> b.distanceData = v, b -> b.distanceData)
        .documentation("Owner AbilityData number that OVERRIDES Distance while present (> 0) — moves can reel the anchor in/out at runtime, the Entity tool's scroll wheel.")
        .add()
        .<Float>append(new KeyedCodec<>("OffsetRight", Codec.FLOAT), (b, v) -> b.offsetRight = v != null ? v : 0.0f, b -> b.offsetRight)
        .documentation("Sideways shift of the anchor point in the owner's VIEW basis (blocks): positive = to their right, "
                + "negative = left. Lets a close-held construct sit off-crosshair (over the first-person arm).")
        .add()
        .<Float>append(new KeyedCodec<>("OffsetUp", Codec.FLOAT), (b, v) -> b.offsetUp = v != null ? v : 0.0f, b -> b.offsetUp)
        .documentation("Vertical shift of the anchor point in the owner's VIEW basis (blocks): negative = below the "
                + "crosshair. Pitch-stable — the offset rides the camera, not world Y.")
        .add()
        .<Boolean>append(new KeyedCodec<>("Always", Codec.BOOLEAN), (b, v) -> b.always = v != null && v, b -> b.always)
        .documentation("Follow the owner's look unconditionally, no Controlled ref needed — the Entity tool's held-drag. A CaptureRef at spawn time CANNOT arm the ref gate (the construct is still a pending CommandBuffer entity with no readable UUID), so spawn-and-immediately-steer constructs use this.")
        .add()
        .build();

    private float distance = 10.0f;
    private float smoothing = 6.0f;
    private float launchSpeed = 8.0f;
    private float driftSpeed = 5.0f;
    private String dataKey = "Controlled";
    private String distanceData = "";
    private float offsetRight;
    private float offsetUp;
    private boolean always;

    private transient int dataKeyIndex = Integer.MIN_VALUE;
    private int dataKeyIndex() {
        if (dataKeyIndex == Integer.MIN_VALUE)
            dataKeyIndex = (dataKey == null || dataKey.isEmpty()) ? -1 : DataKeys.intern(dataKey);
        return dataKeyIndex;
    }

    private transient int distanceDataIndex = Integer.MIN_VALUE;
    private int distanceDataIndex() {
        if (distanceDataIndex == Integer.MIN_VALUE)
            distanceDataIndex = (distanceData == null || distanceData.isEmpty()) ? -1 : DataKeys.intern(distanceData);
        return distanceDataIndex;
    }

    // Per-construct runtime state (the behavior is cloned per spawn as its own component).
    private transient boolean wasControlled;
    private transient double velX;
    private transient double velY;
    private transient double velZ;
    private transient boolean drifting;
    private transient double driftX;
    private transient double driftY;
    private transient double driftZ;

    /** Drives the orb's position from the owner's look. */
    @Override
    public Stage stage() {
        return Stage.Motion;
    }

    @Override
    public Component<EntityStore> clone()
    {
        FollowLookBehavior copy = new FollowLookBehavior();
        copy.distance = distance;
        copy.smoothing = smoothing;
        copy.launchSpeed = launchSpeed;
        copy.driftSpeed = driftSpeed;
        copy.dataKey = dataKey;
        copy.distanceData = distanceData;
        copy.offsetRight = offsetRight;
        copy.offsetUp = offsetUp;
        copy.always = always;
        return copy;
    }

    @Override
    public void tick(float dt, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                     Ref<EntityStore> construct)
    {
        if (dt <= 0.0f || commandBuffer.getComponent(construct, ProjectileBehavior.componentType()) != null) {
            return; // launched: projectile motion owns it
        }
        TransformComponent transform = commandBuffer.getComponent(construct, TransformComponent.getComponentType());
        if (transform == null) return;

        // Controlled iff the owner's AbilityData still holds this construct under the ref slot.
        Construct tag = commandBuffer.getComponent(construct, Construct.getComponentType());
        Ref<EntityStore> owner = tag != null ? tag.owner(store) : null;
        boolean controlled = false;
        if (owner != null && owner.isValid()) {
            if (always) {
                controlled = true;
            } else {
                AbilityData ownerData = commandBuffer.getComponent(owner, AbilityData.getComponentType());
                controlled = ownerData != null && ownerData.containsRef(store, dataKeyIndex(), 0L, construct);
            }
        }

        if (controlled) {
            drifting = false;
            follow(dt, owner, commandBuffer, transform);
            wasControlled = true;
            return;
        }

        if (wasControlled) {
            // Release edge: sweeping fast enough flings the orb along its motion.
            wasControlled = false;
            double speed = Math.sqrt(velX * velX + velY * velY + velZ * velZ);
            if (launchSpeed > 0.0f && speed >= launchSpeed) {
                drifting = true;
                driftX = velX / speed * driftSpeed;
                driftY = velY / speed * driftSpeed;
                driftZ = velZ / speed * driftSpeed;
            }
            velX = 0.0;
            velY = 0.0;
            velZ = 0.0;
        }

        if (drifting) {
            Vector3d position = transform.getPosition();
            position.x += driftX * dt;
            position.y += driftY * dt;
            position.z += driftZ * dt;
        }
    }

    private void follow(float dt, Ref<EntityStore> owner, CommandBuffer<EntityStore> commandBuffer,
                        TransformComponent transform)
    {
        if (owner == null || !owner.isValid()) return;

        // Live reel: an owner AbilityData number overrides the static Distance while present.
        double reach = distance;
        if (distanceDataIndex() >= 0)
        {
            AbilityData ownerData = commandBuffer.getComponent(owner, AbilityData.getComponentType());
            if (ownerData != null)
            {
                double override = ownerData.getNumber(distanceDataIndex(), 0.0);
                if (override > 0.0) reach = override;
            }
        }

        Transform look = TargetUtil.getLook(owner, commandBuffer);
        Vector3d eye = look.getPosition();
        Vector3d direction = look.getDirection();
        double targetX = eye.x + direction.x * reach;
        double targetY = eye.y + direction.y * reach;
        double targetZ = eye.z + direction.z * reach;

        // View-basis offsets: right = look × worldUp, up = right × look — both unit, so the
        // anchor stays pinned relative to the crosshair as the view yaws AND pitches.
        if (offsetRight != 0.0f || offsetUp != 0.0f)
        {
            double horizontal = Math.sqrt(direction.x * direction.x + direction.z * direction.z);
            if (horizontal > 1.0e-4)
            {
                double rightX = -direction.z / horizontal;
                double rightZ = direction.x / horizontal;
                double upX = -rightZ * direction.y;
                double upZ = rightX * direction.y;
                targetX += rightX * offsetRight + upX * offsetUp;
                targetY += horizontal * offsetUp; // (right × look).y collapses to |horizontal|
                targetZ += rightZ * offsetRight + upZ * offsetUp;
            }
            else
            {
                targetY += offsetUp; // looking straight up/down: no stable right; up falls back to world Y
            }
        }

        // Exponential approach: moves with the look, trailing slightly behind.
        Vector3d position = transform.getPosition();
        double alpha = smoothing <= 0.0f ? 1.0 : 1.0 - Math.exp(-smoothing * dt);
        double dx = (targetX - position.x) * alpha;
        double dy = (targetY - position.y) * alpha;
        double dz = (targetZ - position.z) * alpha;
        position.x += dx;
        position.y += dy;
        position.z += dz;

        // Short-horizon velocity average; the release fling reads the recent sweep.
        double blend = Math.min(1.0, dt * 8.0);
        velX += (dx / dt - velX) * blend;
        velY += (dy / dt - velY) * blend;
        velZ += (dz / dt - velZ) * blend;
    }
}
