package me.antir.abilityframework.builtin.ability3.component.construct.behaviors;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import org.joml.Vector3d;

/**
 * Trails the OWNER at a fixed offset (design doc 8.8): the anchor moves with the owner,
 * so a blood orb, familiar, or floating weapon rides along wherever they go. The offset
 * is captured from the spawn position on the first tick (spawn the construct where it
 * should hover) unless authored explicitly. Position-driven like {@link OrbitBehavior} —
 * the two compose: FollowOwner carries the anchor, Orbit circles it.
 *
 * <pre>{ "Type": "FollowOwner", "Smoothing": 8 }
 * { "Type": "FollowOwner", "OffsetX": 0, "OffsetY": 2.2, "OffsetZ": 0, "Smoothing": 0 }</pre>
 */
public class FollowOwnerBehavior implements ConstructBehavior
{
    public static final BuilderCodec<FollowOwnerBehavior> CODEC = BuilderCodec.builder(FollowOwnerBehavior.class, FollowOwnerBehavior::new)
        .append(new KeyedCodec<>("OffsetX", Codec.FLOAT), (b, v) -> { b.offsetX = v; b.authoredOffset = true; }, b -> b.offsetX)
        .add()
        .append(new KeyedCodec<>("OffsetY", Codec.FLOAT), (b, v) -> { b.offsetY = v; b.authoredOffset = true; }, b -> b.offsetY)
        .add()
        .append(new KeyedCodec<>("OffsetZ", Codec.FLOAT), (b, v) -> { b.offsetZ = v; b.authoredOffset = true; }, b -> b.offsetZ)
        .documentation("Hover offset from the owner's feet; omit all three to capture the spawn offset instead.")
        .add()
        .<Float>append(new KeyedCodec<>("Smoothing", Codec.FLOAT), (b, v) -> b.smoothing = v != null ? v : 8.0f, b -> b.smoothing)
        .documentation("Approach rate toward the anchor (higher snaps tighter); 0 = hard lock to it.")
        .add()
        .build();

    private float offsetX;
    private float offsetY;
    private float offsetZ;
    private boolean authoredOffset;
    private float smoothing = 8.0f;

    private transient boolean captured;
    // Behaviors are per-spawn copies ticked on the world thread; scratch is safe.
    private final transient Vector3d positionScratch = new Vector3d();

    /** Carries the anchor with the owner; Orbit (PostMotion) circles the point this just moved. */
    @Override
    public Stage stage() {
        return Stage.Motion;
    }

    @Override
    public Component<EntityStore> clone()
    {
        FollowOwnerBehavior copy = new FollowOwnerBehavior();
        copy.offsetX = offsetX;
        copy.offsetY = offsetY;
        copy.offsetZ = offsetZ;
        copy.authoredOffset = authoredOffset;
        copy.smoothing = smoothing;
        copy.captured = authoredOffset;
        return copy;
    }

    @Override
    public void tick(float dt, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> construct)
    {
        Construct tag = commandBuffer.getComponent(construct, Construct.getComponentType());
        Ref<EntityStore> owner = tag != null ? tag.owner(store) : null;
        TransformComponent transform = commandBuffer.getComponent(construct, TransformComponent.getComponentType());
        if (owner == null || !owner.isValid() || transform == null) return;

        TransformComponent ownerTransform = commandBuffer.getComponent(owner, TransformComponent.getComponentType());
        if (ownerTransform == null) return;

        Vector3d anchor = ownerTransform.getPosition();
        Vector3d position = transform.getPosition();
        if (!captured)
        {
            captured = true;
            offsetX = (float) (position.x - anchor.x);
            offsetY = (float) (position.y - anchor.y);
            offsetZ = (float) (position.z - anchor.z);
        }

        double targetX = anchor.x + offsetX;
        double targetY = anchor.y + offsetY;
        double targetZ = anchor.z + offsetZ;
        if (smoothing > 0.0f)
        {
            double alpha = Math.min(1.0, smoothing * dt);
            positionScratch.set(
                position.x + (targetX - position.x) * alpha,
                position.y + (targetY - position.y) * alpha,
                position.z + (targetZ - position.z) * alpha);
        }
        else
        {
            positionScratch.set(targetX, targetY, targetZ);
        }
        // setPosition copies the input, so the scratch vector never escapes.
        transform.setPosition(positionScratch);
    }
}
