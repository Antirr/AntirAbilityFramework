package me.antir.abilityframework.builtin.ability3.component.construct.behaviors;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;

/**
 * Owner-steered flight (design doc 8.8): the projectile's heading follows the owner's
 * current look direction, clamped server-side to the definition turn rate (the look is
 * a suggestion, never an authority). Owner gone → flies straight on. A dedicated
 * ProjectileSteer packet can replace the look source later without touching this shape.
 *
 * <pre>{ "Type": "Controlled", "TurnRateDegrees": 180 }</pre>
 */
public class ControlledBehavior implements ConstructBehavior
{
    public static final BuilderCodec<ControlledBehavior> CODEC = BuilderCodec.builder(ControlledBehavior.class, ControlledBehavior::new)
        .append(new KeyedCodec<>("TurnRateDegrees", Codec.FLOAT), (b, v) -> b.turnRateDegrees = v, b -> b.turnRateDegrees).add()
        .append(new KeyedCodec<>("DataKey", Codec.STRING), (b, v) -> b.dataKey = v != null ? v : "", b -> b.dataKey)
        .documentation("Only steer while the owner's AbilityData holds this construct under this ref slot (Grab CaptureRef / Release ConsumeRef). Empty = always steer.").add()
        .build();

    private float turnRateDegrees = 180.0f;
    private String dataKey = "";

    private transient int dataKeyIndex = Integer.MIN_VALUE;
    private int dataKeyIndex() {
        if (dataKeyIndex == Integer.MIN_VALUE)
            dataKeyIndex = (dataKey == null || dataKey.isEmpty()) ? -1 : DataKeys.intern(dataKey);
        return dataKeyIndex;
    }

    /** Steers the projectile's velocity, so it must run before the projectile integrates it. */
    @Override
    public Stage stage() {
        return Stage.Steer;
    }

    @Override
    public Component<EntityStore> clone()
    {
        ControlledBehavior copy = new ControlledBehavior();
        copy.turnRateDegrees = turnRateDegrees;
        copy.dataKey = dataKey;
        return copy;
    }

    @Override
    public void tick(float dt, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> construct)
    {
        ProjectileBehavior projectile = commandBuffer.getComponent(construct, ProjectileBehavior.componentType());
        if (projectile == null) return;

        Construct tag = commandBuffer.getComponent(construct, Construct.getComponentType());
        Ref<EntityStore> owner = tag != null ? tag.owner(store) : null;
        if (owner == null || !owner.isValid()) return;

        if (!dataKey.isEmpty())
        {
            AbilityData ownerData = commandBuffer.getComponent(owner, AbilityData.getComponentType());
            if (ownerData == null || !ownerData.containsRef(store, dataKeyIndex(), 0L, construct)) return;
        }

        HeadRotation head = commandBuffer.getComponent(owner, HeadRotation.getComponentType());
        if (head == null) return;

        Steering.steer(projectile.velocity, head.getDirection(), Math.toRadians(turnRateDegrees) * dt);
    }
}