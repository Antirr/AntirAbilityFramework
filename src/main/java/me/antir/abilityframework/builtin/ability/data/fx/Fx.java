package me.antir.abilityframework.builtin.ability.data.fx;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.spatial.SpatialResource;
import com.hypixel.hytale.protocol.ToClientPacket;
import com.hypixel.hytale.server.core.modules.entity.EntityModule;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Delivers every presentation packet to its audience.
 *
 * <ul>
 * <li>Viewers come from the player spatial tree, like the engine's own particle and sound paths.
 *     {@link Audience#Self} skips the tree so range never gates the caster's own feedback.</li>
 * <li>{@link SpatialResource#getThreadLocalReferenceList()} is one shared list per thread: never
 *     start a second collect while iterating (callbacks must not call back into here).</li>
 * </ul>
 */
public final class Fx
{
    /** The engine's default particle visibility distance. */
    public static final double DEFAULT_RANGE = ParticleUtil.DEFAULT_PARTICLE_DISTANCE;

    private Fx() {}

    /**
     * @param subject  who the audience is relative to; null means {@link Audience#Self} reaches nobody
     *                 and {@link Audience#Others} excludes nobody
     * @param centre   where viewers are collected; ignored by {@link Audience#Self}
     * @param range    or 0 for {@link #DEFAULT_RANGE}
     */
    public static void send(AbilityContext ctx, @Nullable Ref<EntityStore> subject, Audience audience,
                            @Nullable Vector3d centre, double range, ToClientPacket packet)
    {
        // One packet object shared by every recipient, so the cache serialises it once.
        each(ctx, subject, audience, centre, range,
            (player, distance) -> player.getPacketHandler().write(packet));
    }

    /** Hands each recipient and its distance to {@code out}, for packets that differ per recipient. */
    public static void each(AbilityContext ctx, @Nullable Ref<EntityStore> subject, Audience audience,
                            @Nullable Vector3d centre, double range, Viewer out)
    {
        if (audience == Audience.Self)
        {
            if (subject == null || !subject.isValid()) return;

            PlayerRef player = ctx.getComponent(subject, PlayerRef.getComponentType());
            if (player != null) out.accept(player, 0.0);
            return;
        }
        if (centre == null) return;

        ComponentAccessor<EntityStore> store = ctx.getStore();
        SpatialResource<Ref<EntityStore>, EntityStore> players =
            store.getResource(EntityModule.get().getPlayerSpatialResourceType());

        List<Ref<EntityStore>> nearby = SpatialResource.getThreadLocalReferenceList();
        players.getSpatialStructure().collect(centre, range > 0.0 ? range : DEFAULT_RANGE, nearby);

        // By index: two Refs to one entity are not guaranteed to be the same instance.
        int excluded = audience == Audience.Others && subject != null && subject.isValid()
            ? subject.getIndex() : -1;

        for (int i = 0; i < nearby.size(); i++)
        {
            Ref<EntityStore> viewer = nearby.get(i);
            if (viewer == null || !viewer.isValid() || viewer.getIndex() == excluded) continue;

            PlayerRef player = store.getComponent(viewer, PlayerRef.getComponentType());
            if (player == null) continue;

            TransformComponent transform = store.getComponent(viewer, TransformComponent.getComponentType());
            out.accept(player, transform != null ? centre.distance(transform.getPosition()) : 0.0);
        }
    }

    @FunctionalInterface
    public interface Viewer
    {
        void accept(PlayerRef player, double distance);
    }

    /** A copy of the entity's position, or null. */
    @Nullable
    public static Vector3d positionOf(AbilityContext ctx, @Nullable Ref<EntityStore> ref)
    {
        if (ref == null || !ref.isValid()) return null;

        TransformComponent transform = ctx.getComponent(ref, TransformComponent.getComponentType());
        return transform != null ? new Vector3d(transform.getPosition()) : null;
    }
}
