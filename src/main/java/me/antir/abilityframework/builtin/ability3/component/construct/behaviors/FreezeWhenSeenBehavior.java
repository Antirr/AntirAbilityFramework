package me.antir.abilityframework.builtin.ability3.component.construct.behaviors;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.TargetUtil;
import me.antir.abilityframework.builtin.ability3.component.runtime.Suspension;
import me.antir.abilityframework.builtin.ability3.core.query.EntityScan;
import me.antir.abilityframework.builtin.ability3.core.runner.SuspensionOps;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.world.BlockOps;
import org.joml.Vector3d;

/**
 * Gaze-pause (design doc 8.8): freezes Motion+Actions while any player within range
 * looks at the construct (view-cone + optional LOS), resumes when unobserved. Checks
 * are staggered by entity id. Suspends through the same Suspension channels as
 * everything else, so the freeze replicates and composes.
 *
 * <pre>{ "Type": "FreezeWhenSeen", "Cone": 35, "Range": 24, "RequireLOS": true }</pre>
 */
public class FreezeWhenSeenBehavior implements ConstructBehavior
{
    private static final int CHECK_INTERVAL_TICKS = 3;
    private static final int FREEZE_CHANNELS = Suspension.MOTION | Suspension.ACTIONS;

    public static final BuilderCodec<FreezeWhenSeenBehavior> CODEC = BuilderCodec.builder(FreezeWhenSeenBehavior.class, FreezeWhenSeenBehavior::new)
        .<Float>append(new KeyedCodec<>("Cone", Codec.FLOAT), (b, v) -> b.coneDegrees = v, b -> b.coneDegrees)
        .add()
        .<Float>append(new KeyedCodec<>("Range", Codec.FLOAT), (b, v) -> b.range = v, b -> b.range)
        .add()
        .append(new KeyedCodec<>("RequireLOS", Codec.BOOLEAN), (b, v) -> b.requireLos = v, b -> b.requireLos)
        .add()
        .build();

    private float coneDegrees = 35.0f;
    private float range = 24.0f;
    private boolean requireLos = true;

    private transient boolean frozeIt;

    @Override
    public Component<EntityStore> clone()
    {
        FreezeWhenSeenBehavior copy = new FreezeWhenSeenBehavior();
        copy.coneDegrees = coneDegrees;
        copy.range = range;
        copy.requireLos = requireLos;
        return copy;
    }

    @Override
    public void tick(float dt, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> construct)
    {
        World world = store.getExternalData().getWorld();
        if ((world.getTick() + (construct.getIndex() & 3)) % CHECK_INTERVAL_TICKS != 0) return;

        TransformComponent transform = commandBuffer.getComponent(construct, TransformComponent.getComponentType());
        if (transform == null) return;

        Vector3d position = new Vector3d(transform.getPosition()).add(0.0, 0.9, 0.0);

        final boolean[] seen = {false};
        EntityScan.nearby(commandBuffer, position, range, EntityScan.Scope.Tangible, viewer -> {
            if (seen[0] || commandBuffer.getComponent(viewer, PlayerRef.getComponentType()) == null) {
                return;
            }
            if (isLookingAt(world, commandBuffer, viewer, position)) {
                seen[0] = true;
            }
        }, viewer -> !AbilityContext.sameEntity(viewer, construct));

        long tick = world.getTick();
        if (seen[0] && !frozeIt) {
            SuspensionOps.suspend(commandBuffer, construct, FREEZE_CHANNELS, tick, world.getTps());
            frozeIt = true;
        } else if (!seen[0] && frozeIt) {
            SuspensionOps.resume(commandBuffer, construct, FREEZE_CHANNELS, tick, world.getTps());
            frozeIt = false;
        }
    }

    private boolean isLookingAt(World world, CommandBuffer<EntityStore> commandBuffer,
                                Ref<EntityStore> viewer, Vector3d targetPos)
    {
        TransformComponent viewerTransform = commandBuffer.getComponent(viewer, TransformComponent.getComponentType());
        HeadRotation head = commandBuffer.getComponent(viewer, HeadRotation.getComponentType());
        if (viewerTransform == null || head == null) return false;

        Vector3d eye = new Vector3d(viewerTransform.getPosition());
        ModelComponent model = commandBuffer.getComponent(viewer, ModelComponent.getComponentType());
        if (model != null) {
            eye.add(0.0, model.getModel().getEyeHeight(viewer, commandBuffer), 0.0);
        } else {
            eye.add(0.0, 1.6, 0.0);
        }
        Vector3d toTarget = new Vector3d(targetPos).sub(eye);
        double distance = toTarget.length();
        if (distance < 1.0e-6) return true;

        toTarget.div(distance);
        if (Math.toDegrees(head.getDirection().angle(toTarget)) > coneDegrees * 0.5f) return false;
        if (!requireLos) return true;

        int airId = BlockOps.airBlockId();
        return TargetUtil.getTargetBlock(world, (blockId, fluidId) -> blockId != airId,
            eye.x, eye.y, eye.z, toTarget.x, toTarget.y, toTarget.z, Math.max(0.0, distance - 0.5)) == null;
    }
}
