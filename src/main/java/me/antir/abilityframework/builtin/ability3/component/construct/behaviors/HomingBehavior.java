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
import me.antir.abilityframework.builtin.ability3.component.Marker.MarkQueries;
import me.antir.abilityframework.builtin.ability3.core.query.EntityScan;
import me.antir.abilityframework.builtin.ability3.component.construct.ConstructFilter;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import org.joml.Vector3d;

/**
 * Turn-rate-clamped steer toward the nearest target (design doc 8.8), with periodic
 * staggered re-acquisition through the spatial trees. Acts on the ProjectileBehavior
 * velocity, so it only does something on projectile constructs.
 *
 * <pre>{ "Type": "Homing", "TurnRateDegrees": 120, "Range": 24, "ReacquireSeconds": 0.5 }</pre>
 */
public class HomingBehavior implements ConstructBehavior
{
    public static final BuilderCodec<HomingBehavior> CODEC = BuilderCodec.builder(HomingBehavior.class, HomingBehavior::new)
        .append(new KeyedCodec<>("TurnRateDegrees", Codec.FLOAT), (b, v) -> b.turnRateDegrees = v, b -> b.turnRateDegrees).add()
        .append(new KeyedCodec<>("Range", Codec.FLOAT), (b, v) -> b.range = v, b -> b.range).add()
        .append(new KeyedCodec<>("ReacquireSeconds", Codec.FLOAT), (b, v) -> b.reacquireSeconds = v, b -> b.reacquireSeconds).add()
        .append(new KeyedCodec<>("Filter", ConstructFilter.CODEC), (b, v) -> b.filter = v, b -> b.filter).add()
        .append(new KeyedCodec<>("RequireMark", Codec.BOOLEAN), (b, v) -> b.requireMark = v != null && v, b -> b.requireMark)
        .documentation("Only acquire entities carrying a SureHitTarget mark from this construct's owner "
            + "(MarkTarget). The sure-hit lock: a domain's wave homes onto its marked occupants and "
            + "ignores bystanders.").add()
        .build();

    private float turnRateDegrees = 120.0f;
    private float range = 24.0f;
    private float reacquireSeconds = 0.5f;
    private ConstructFilter filter;
    private boolean requireMark;

    // Per-spawn state.
    private transient Ref<EntityStore> target;
    private transient long nextAcquireTick;
    /** Pre-assigned target (weighted volleys): never re-acquires someone else. */
    private transient boolean locked;

    /** Steers the projectile's velocity, so it must run before the projectile integrates it. */
    @Override
    public Stage stage() {
        return Stage.Steer;
    }

    @Override
    public Component<EntityStore> clone()
    {
        HomingBehavior copy = new HomingBehavior();
        copy.turnRateDegrees = turnRateDegrees;
        copy.range = range;
        copy.reacquireSeconds = reacquireSeconds;
        copy.filter = filter;
        copy.requireMark = requireMark;
        return copy;
    }

    /** Code-side construction with a pre-assigned target (design doc §11, Dagon's swarm). */
    public static HomingBehavior lockedOn(Ref<EntityStore> target, float turnRateDegrees, float range)
    {
        HomingBehavior behavior = new HomingBehavior();
        behavior.turnRateDegrees = turnRateDegrees;
        behavior.range = range;
        behavior.target = target;
        behavior.locked = true;
        return behavior;
    }

    @Override
    public void tick(float dt, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> construct)
    {
        ProjectileBehavior projectile = commandBuffer.getComponent(construct, ProjectileBehavior.componentType());
        TransformComponent transform = commandBuffer.getComponent(construct, TransformComponent.getComponentType());
        if (projectile == null || transform == null) return;
        if (projectile.launchPlan != null) return; // hasn't launched yet — the launch owns its aim

        Vector3d position = transform.getPosition();
        long tick = store.getExternalData().getWorld().getTick();

        if (locked && (target == null || !target.isValid())) return; // assigned prey only
        if ((target == null || !target.isValid()) && tick >= nextAcquireTick)
        {
            acquire(store, commandBuffer, construct, position);
            int interval = Math.max(1, Math.round(reacquireSeconds * store.getExternalData().getWorld().getTps()));
            // Stagger re-acquisition by entity id so swarms don't sync up.
            nextAcquireTick = tick + interval + (construct.getIndex() & 3);
        }
        if (target == null || !target.isValid()) return;

        TransformComponent targetTransform = commandBuffer.getComponent(target, TransformComponent.getComponentType());
        if (targetTransform == null)
        {
            target = null;
            return;
        }
        Vector3d targetPos = targetTransform.getPosition();
        double desiredX = targetPos.x - position.x;
        double desiredY = targetPos.y + 0.9 - position.y;
        double desiredZ = targetPos.z - position.z;
        if (desiredX * desiredX + desiredY * desiredY + desiredZ * desiredZ > (double) range * range * 4.0)
        {
            target = null;
            return;
        }
        Steering.steer(projectile.velocity, desiredX, desiredY, desiredZ, Math.toRadians(turnRateDegrees) * dt);
    }

    private void acquire(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> construct, Vector3d position)
    {
        Construct tag = commandBuffer.getComponent(construct, Construct.getComponentType());
        Ref<EntityStore> owner = tag != null ? tag.owner(store) : null;
        long tick = store.getExternalData().getWorld().getTick();
        Vector3d center = new Vector3d(position);
        final Ref<EntityStore>[] best = new Ref[]{null};
        final double[] bestDistSq = {Double.POSITIVE_INFINITY};
        EntityScan.nearby(commandBuffer, center, range, EntityScan.Scope.Tangible, candidate ->
        {
            TransformComponent candidateTransform = commandBuffer.getComponent(candidate, TransformComponent.getComponentType());
            if (candidateTransform == null) return;

            double distSq = candidateTransform.getPosition().distanceSquared(center);
            if (distSq < bestDistSq[0])
            {
                bestDistSq[0] = distSq;
                best[0] = candidate;
            }
        },
                candidate ->
        {
            if (AbilityContext.sameEntity(candidate, construct) || (owner != null && AbilityContext.sameEntity(candidate, owner))) return false;
            // Never chase the owner's own constructs/projectiles.
            Construct candidateTag = commandBuffer.getComponent(candidate, Construct.getComponentType());
            if (candidateTag != null && tag != null && candidateTag.isOwnedBy(tag.ownerUuid)) return false;
            // RequireMark: the sure-hit lock — only seek targets this owner has marked.
            if (requireMark)
            {
                if (tag == null || !MarkQueries.markedBy(commandBuffer, candidate, tag.ownerUuid, tick)) return false;
            }
            return filter == null || filter.test(commandBuffer, owner, candidate);
        });
        target = best[0];
    }
}
