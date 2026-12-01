package me.antir.abilityframework.builtin.ability3.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.SystemGroup;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.protocol.AnimationSlot;
import com.hypixel.hytale.server.core.entity.AnimationUtils;
import com.hypixel.hytale.server.core.entity.Frozen;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.Marker.PullHold;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ConstructBehavior;
import me.antir.abilityframework.builtin.ability3.core.action.motion.PinOps;
import me.antir.abilityframework.builtin.ability3.systems.construct.behavior.BehaviorStages;
import org.joml.Vector3d;

import javax.annotation.Nonnull;

/**
 * Drives a STICKY {@code Pin} session (the Entity-tool carry): every tick each pinned entity gets
 * an ABSOLUTE transform write — the {@code BuilderToolSetEntityTransform} channel, no velocity, no
 * radius re-check, so a fast sweep can never drop the cargo. The written position is shaped, not a
 * rigid snap: the captured offset REELS toward the holder's center (speed ramping up as it closes,
 * settling at HoldRadius), and the captive TRAILS the moving anchor through its own per-entity
 * exponential smoothing — a beat behind the holder, each on its own cadence. Runs in the construct
 * PostMotion stage so the holder (moved by FollowLook/Projectile in Motion) is already at this
 * tick's position. While the holder lives the release stamp is refreshed here; once it despawns
 * (or an {@code Unpin} releases the captive) the stamp lapses and {@code PullHoldSystem} unfreezes
 * it (session end).
 */
public final class PinFollowSystem extends EntityTickingSystem<EntityStore>
{
    @Override
    public SystemGroup<EntityStore> getGroup() {
        return BehaviorStages.groupFor(ConstructBehavior.Stage.PostMotion);
    }

    @Nonnull
    @Override
    public Query<EntityStore> getQuery() {
        return Query.and(PullHold.getComponentType());
    }

    @Override
    public void tick(float dt, int index, @Nonnull ArchetypeChunk<EntityStore> chunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        PullHold hold = chunk.getComponent(index, PullHold.getComponentType());
        if (hold == null || !hold.pinned) return;

        long now = store.getExternalData().getWorld().getTick();

        // TRANSIENT session (a launched orb's mid-flight sweep) ran out — release now, even though
        // the holder still lives, and leave the marker as a re-capture immunity so the fly-by can't
        // instantly re-grab what it just dropped.
        if (hold.expireTick > 0 && now >= hold.expireTick)
        {
            Ref<EntityStore> self = chunk.getReferenceTo(index);
            if (!hold.keepAnim) AnimationUtils.stopAnimation(self, AnimationSlot.Movement, commandBuffer);
            commandBuffer.tryRemoveComponent(self, Frozen.getComponentType());
            hold.pinned = false;
            hold.holder = null;
            hold.releaseTick = now + PinOps.TRANSIENT_IMMUNITY_TICKS;
            return;
        }

        Ref<EntityStore> holder = hold.holder;
        if (holder == null || !holder.isValid()) return; // stamp lapses -> PullHoldSystem releases
        TransformComponent holderTransform = store.getComponent(holder, TransformComponent.getComponentType());
        if (holderTransform == null) return;

        TransformComponent transform = chunk.getComponent(index, TransformComponent.getComponentType());
        if (transform == null) return;

        // Externally-stamped sessions (grab channels) live only as long as their driver keeps
        // stamping; self-refreshing here would make them immortal until the holder despawns.
        if (!hold.externalStamp)
            hold.releaseTick = now + PinOps.RELEASE_GRACE_TICKS;

        // REEL: the captured offset shrinks toward HoldRadius — ReelSpeed at the capture edge,
        // gaining ReelRamp linearly as it closes (faster the closer it gets).
        double d = Math.sqrt(hold.pinX * hold.pinX + hold.pinY * hold.pinY + hold.pinZ * hold.pinZ);
        if (d > hold.holdRadius && d > 1.0e-6)
        {
            double closeness = hold.captureDistance > 1.0e-6
                ? Math.max(0.0, Math.min(1.0, 1.0 - d / hold.captureDistance)) : 1.0;
            double speed = hold.reelSpeed + hold.reelRamp * closeness;
            if (speed > 0.0)
            {
                double shrunk = Math.max(hold.holdRadius, d - speed * dt);
                double s = shrunk / d;
                hold.pinX *= s;
                hold.pinY *= s;
                hold.pinZ *= s;
            }
        }

        // TRAIL: the captive glides toward the (moving) anchor through per-entity exponential
        // smoothing — a beat behind the holder, each captive on its own cadence. Still an
        // ABSOLUTE transform write; the smoothing only shapes the target it is written to.
        Vector3d center = holderTransform.getPosition();
        double targetX = center.x + hold.pinX;
        double targetY = center.y + hold.pinY;
        double targetZ = center.z + hold.pinZ;
        Vector3d position = transform.getPosition();
        double alpha = hold.smoothing <= 0.0 ? 1.0 : 1.0 - Math.exp(-hold.smoothing * dt);
        transform.setPosition(new Vector3d(
            position.x + (targetX - position.x) * alpha,
            position.y + (targetY - position.y) * alpha,
            position.z + (targetZ - position.z) * alpha));
    }
}
