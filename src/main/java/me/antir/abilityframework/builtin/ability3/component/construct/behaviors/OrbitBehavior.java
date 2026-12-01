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
 * Circles the owner (design doc 8.8): position-driven, so it works on any construct,
 * not just projectiles. Phase is seeded from the construct id so multiple orbiters
 * spread out naturally.
 *
 * <pre>{ "Type": "Orbit", "Radius": 2.5, "DegreesPerSecond": 90, "HeightOffset": 1.2 }</pre>
 */
public class OrbitBehavior implements ConstructBehavior
{
    public static final BuilderCodec<OrbitBehavior> CODEC = BuilderCodec.builder(OrbitBehavior.class, OrbitBehavior::new)
        .<Float>append(new KeyedCodec<>("Radius", Codec.FLOAT), (b, v) -> b.radius = v, b -> b.radius)
        .add()
        .<Float>append(new KeyedCodec<>("DegreesPerSecond", Codec.FLOAT), (b, v) -> b.degreesPerSecond = v, b -> b.degreesPerSecond)
        .add()
        .<Float>append(new KeyedCodec<>("HeightOffset", Codec.FLOAT), (b, v) -> b.heightOffset = v, b -> b.heightOffset)
        .add()
        .build();

    private float radius = 2.5f;
    private float degreesPerSecond = 90.0f;
    private float heightOffset = 1.0f;

    private transient double angle = Double.NaN;
    // Behaviors are per-spawn copies ticked on the world thread; scratch is safe.
    private final transient Vector3d positionScratch = new Vector3d();

    /** Circles the owner AFTER FollowOwner (Motion) has moved the anchor — layers on top of it. */
    @Override
    public Stage stage() {
        return Stage.PostMotion;
    }

    @Override
    public Class<?>[] runsAfter() {
        return new Class<?>[] {FollowOwnerBehavior.class};
    }

    @Override
    public Component<EntityStore> clone()
    {
        OrbitBehavior copy = new OrbitBehavior();
        copy.radius = radius;
        copy.degreesPerSecond = degreesPerSecond;
        copy.heightOffset = heightOffset;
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

        if (Double.isNaN(angle)) {
            angle = (construct.getIndex() * 0.61803398875) % (Math.PI * 2.0);
        }
        angle += Math.toRadians(degreesPerSecond) * dt;
        Vector3d center = ownerTransform.getPosition();
        // setPosition copies the input, so the scratch vector never escapes.
        transform.setPosition(positionScratch.set(
            center.x + Math.cos(angle) * radius,
            center.y + heightOffset,
            center.z + Math.sin(angle) * radius));
    }
}
