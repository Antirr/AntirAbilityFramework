package me.antir.abilityframework.builtin.ability7.builtin.projectilecatch;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.entity.entities.ProjectileComponent;
import com.hypixel.hytale.server.core.modules.entity.DespawnComponent;
import com.hypixel.hytale.server.core.modules.entity.component.BoundingBox;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.tracker.EntityTrackerSystems;
import com.hypixel.hytale.server.core.modules.entity.tracker.NetworkId;
import com.hypixel.hytale.server.core.modules.physics.component.Velocity;
import com.hypixel.hytale.server.core.modules.projectile.component.PredictedProjectile;
import com.hypixel.hytale.server.core.modules.projectile.config.StandardPhysicsProvider;
import com.hypixel.hytale.server.core.modules.time.TimeResource;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * How a caught projectile becomes a live one again: same kind, same interactions (so it still damages
 * whatever it hits next), placed and aimed where its frozen copy is, at the speed it was caught at and
 * with what was left of its lifetime.
 */
public sealed interface Relaunch permits Relaunch.Standard, Relaunch.Legacy
{
    /** Returns the new projectile, or null when there was nothing left to rebuild. */
    @Nullable
    Ref<EntityStore> launch(ComponentAccessor<EntityStore> access, Vector3d position, Rotation3f rotation, Rotation3f head,
                            Vector3d velocity, long lifeMillis);

    private static void despawn(ComponentAccessor<EntityStore> access, Holder<EntityStore> holder, long lifeMillis)
    {
        if (lifeMillis < 0) return;
        TimeResource time = access.getResource(TimeResource.getResourceType());
        holder.putComponent(DespawnComponent.getComponentType(), DespawnComponent.despawnInMilliseconds(time, Math.max(250L, lifeMillis)));
    }

    // ======================== STANDARD ========================
    /**
     * A {@code ProjectileConfig} projectile (player bows, most new content). The entity keeps no config
     * id, so the original's components are kept whole in {@link #holder} as it is removed, and re-added
     * with a fresh body: new transform, network id, velocity and physics state. A client-predicted shot
     * comes back server-owned, so the server's impact handler (and its hit chain) decides the next hit.
     */
    record Standard(Holder<EntityStore> holder) implements Relaunch
    {
        @Nullable
        @Override
        public Ref<EntityStore> launch(ComponentAccessor<EntityStore> access, Vector3d position, Rotation3f rotation, Rotation3f head,
                                       Vector3d velocity, long lifeMillis)
        {
            // Empty when something else removed the projectile before our removal ran.
            StandardPhysicsProvider old = holder.getComponent(StandardPhysicsProvider.getComponentType());
            BoundingBox box = holder.getComponent(BoundingBox.getComponentType());
            if (old == null || box == null) return null;

            holder.putComponent(TransformComponent.getComponentType(), new TransformComponent(new Vector3d(position), new Rotation3f(rotation)));
            holder.putComponent(HeadRotation.getComponentType(), new HeadRotation(head));
            holder.putComponent(NetworkId.getComponentType(), new NetworkId(access.getExternalData().takeNextNetworkId()));
            // Per-viewer tracking state of the old entity; the tracker gives the new one its own.
            holder.tryRemoveComponent(EntityTrackerSystems.Visible.getComponentType());
            if (holder.tryRemoveComponent(PredictedProjectile.getComponentType()))
                holder.tryRemoveComponent(UUIDComponent.getComponentType());
            holder.putComponent(Velocity.getComponentType(), new Velocity());
            holder.putComponent(StandardPhysicsProvider.getComponentType(),
                new StandardPhysicsProvider(box, old.getCreatorUuid(), old.getPhysicsConfig(), new Vector3d(velocity), false));
            despawn(access, holder, lifeMillis);
            return access.addEntity(holder, AddReason.SPAWN);
        }
    }

    // ======================== LEGACY ========================
    /**
     * A {@code Projectile} asset projectile ({@code LaunchProjectile}: skeleton and NPC archers). Rebuilt
     * through the engine's own launch path from its asset name, then moved back onto the frozen copy
     * (the launch offsets it from a muzzle) and given the caught velocity in place of muzzle velocity.
     */
    record Legacy(String assetName, @Nullable UUID creator) implements Relaunch
    {
        @Nullable
        @Override
        public Ref<EntityStore> launch(ComponentAccessor<EntityStore> access, Vector3d position, Rotation3f rotation, Rotation3f head,
                                       Vector3d velocity, long lifeMillis)
        {
            TimeResource time = access.getResource(TimeResource.getResourceType());
            Holder<EntityStore> holder = ProjectileComponent.assembleDefaultProjectile(time, assetName, new Vector3d(position), new Rotation3f(rotation));
            ProjectileComponent projectile = holder.getComponent(ProjectileComponent.getComponentType());
            if (projectile == null) return null;
            if (projectile.getProjectile() == null && !projectile.initialize()) return null;

            // An unknown shooter resolves to no ref, which the engine reads as "the projectile shot itself".
            projectile.shoot(holder, creator != null ? creator : new UUID(0L, 0L), position.x, position.y, position.z, rotation.yaw(), rotation.pitch());
            holder.getComponent(TransformComponent.getComponentType()).setPosition(position);
            projectile.getSimplePhysicsProvider().setVelocity(new Vector3d(velocity));
            despawn(access, holder, lifeMillis);
            return access.addEntity(holder, AddReason.SPAWN);
        }
    }
}
