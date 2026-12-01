package me.antir.abilityframework.builtin.ability3.core.vfx;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.spatial.SpatialResource;
import com.hypixel.hytale.protocol.Color;
import com.hypixel.hytale.protocol.EntityPart;
import com.hypixel.hytale.protocol.ModelParticle;
import com.hypixel.hytale.protocol.ToClientPacket;
import com.hypixel.hytale.protocol.packets.entities.SpawnModelParticles;
import com.hypixel.hytale.server.core.modules.entity.EntityModule;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.tracker.NetworkId;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.List;

/**
 * Particle-spawn primitives shared by the {@code SpawnParticle}/{@code SpawnModelParticle}/
 * {@code WeaponTrail}/{@code SpawnBlockParticle} actions, the {@code /aaf vfx} command and the
 * content re-emitters. Every entry point takes a {@link ComponentAccessor} (the world
 * {@code Store} on the command/main thread, or a {@code CommandBuffer} inside a scheduled wheel
 * task), broadcasting to the players the engine already collects for particle range — so a
 * caller never re-implements spatial collection.
 */
public final class Vfx
{
    private Vfx()
    {
    }

    /**
     * Broadcasts {@code packet} to every player within {@code range} of {@code pos},
     * skipping {@code exclude} (first-person exclusion) — the shared collect-and-write
     * loop under every particle path here.
     */
    public static void broadcast(ComponentAccessor<EntityStore> accessor, Vector3d pos, double range,
                                 Ref<EntityStore> exclude, ToClientPacket packet)
    {
        SpatialResource<Ref<EntityStore>, EntityStore> spatial =
            accessor.getResource(EntityModule.get().getPlayerSpatialResourceType());
        List<Ref<EntityStore>> playerRefs = SpatialResource.getThreadLocalReferenceList();
        spatial.getSpatialStructure().collect(pos, range, playerRefs);

        for (Ref<EntityStore> playerRef : playerRefs) {
            if (!playerRef.isValid() || (exclude != null && playerRef.equals(exclude))) {
                continue;
            }
            PlayerRef player = accessor.getComponent(playerRef, PlayerRef.getComponentType());
            if (player != null) {
                player.getPacketHandler().write(packet);
            }
        }
    }

    /** The entity's current position, or null if it is gone or has no transform. */
    public static Vector3d entityPosition(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> ref)
    {
        if (ref == null || !ref.isValid()) return null;

        TransformComponent transform = accessor.getComponent(ref, TransformComponent.getComponentType());
        return transform != null ? new Vector3d(transform.getPosition()) : null;
    }

    /**
     * Spawns {@code systemId} <em>attached to an entity's model</em> (the {@link SpawnModelParticles}
     * path), optionally on a named {@code bone} and tinted with {@code color}. Follows the model unless
     * {@code detached}; {@code clear} sends a stop for that id/part/bone instead of spawning (how a
     * looping attached system is torn down). Returns false if the entity is gone or lacks a
     * NetworkId/transform.
     */
    public static boolean emitModelParticle(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> ref,
                                            String systemId, EntityPart part, String bone, Color color,
                                            float scale, Vector3f offset, boolean detached, boolean clear,
                                            double range, Ref<EntityStore> exclude)
    {
        return emitModelParticle(accessor, ref, systemId, part, bone, color, scale, offset, null,
            detached, clear, range, exclude);
    }

    /** Rotated variant: {@code rotation} is the ModelParticle rotationOffset (degrees yaw/pitch/roll)
     *  — how the native dash trails orient their streak systems (e.g. Roll 90 for the cross streak). */
    public static boolean emitModelParticle(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> ref,
                                            String systemId, EntityPart part, String bone, Color color,
                                            float scale, Vector3f offset, com.hypixel.hytale.protocol.Direction rotation,
                                            boolean detached, boolean clear,
                                            double range, Ref<EntityStore> exclude)
    {
        if (ref == null || !ref.isValid()) return false;

        NetworkId net = accessor.getComponent(ref, NetworkId.getComponentType());
        if (net == null) return false;

        Vector3d pos = entityPosition(accessor, ref);
        if (pos == null) return false;

        String node = (bone != null && bone.isEmpty()) ? null : bone;
        ModelParticle particle = new ModelParticle(systemId, scale, color, part, node, offset, rotation, detached, clear);
        SpawnModelParticles packet = new SpawnModelParticles(net.getId(), new ModelParticle[] {particle});
        broadcast(accessor, pos, range, exclude, packet);
        return true;
    }

    /**
     * Spawns {@code systemId} in world space at the entity's <em>current</em> position (plus
     * {@code yOffset}). This is the reliable VFX path — model-attached systems ({@link #emitModelParticle})
     * don't render dependably, so a "following" aura is this re-spawned at the entity each tick instead.
     * Returns false if the entity is gone or lacks a transform.
     */
    public static boolean spawnWorldAtEntity(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> ref,
                                             String systemId, float scale, Color color,
                                             double yOffset, float maxDuration, double range)
    {
        Vector3d pos = entityPosition(accessor, ref);
        if (pos == null) return false;

        spawnWorld(accessor, null, pos.add(0.0, yOffset, 0.0), systemId, 0f, 0f, 0f, scale, color, maxDuration, range);
        return true;
    }

    /**
     * Spawns {@code systemId} in world space at {@code pos} with an optional {@code color} tint and a
     * lifetime cap ({@code maxDuration} of 0 = the system's own lifetime). {@code source}, if non-null,
     * is excluded from the broadcast (first-person exclusion).
     */
    public static void spawnWorld(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> source,
                                  Vector3d pos, String systemId, float yaw, float pitch, float roll,
                                  float scale, Color color, float maxDuration, double range)
    {
        if (pos == null) return;

        SpatialResource<Ref<EntityStore>, EntityStore> spatial =
            accessor.getResource(EntityModule.get().getPlayerSpatialResourceType());
        List<Ref<EntityStore>> playerRefs = SpatialResource.getThreadLocalReferenceList();
        spatial.getSpatialStructure().collect(pos, range, playerRefs);

        ParticleUtil.spawnParticleEffect(systemId, pos.x(), pos.y(), pos.z(), yaw, pitch, roll,
            scale, color, source, playerRefs, accessor, maxDuration);
    }
}
