package me.antir.abilityframework.builtin.ability3.core.query;

import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.spatial.SpatialResource;
import com.hypixel.hytale.server.core.modules.collision.CollisionModule;
import com.hypixel.hytale.server.core.modules.entity.EntityModule;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Nearby-entity spatial scan with an explicit category scope — the framework's
 * leaner stand-in for {@code Selector.selectNearbyEntities}, which always unions three
 * KD-trees (players + entities + dropped items).
 *
 * <p>{@link Scope#Tangible} hits the single collision KD-tree the engine maintains for
 * solid bodies ({@link CollisionModule#getTangibleEntitySpatialResourceType()}): every
 * entity with a bounding box that isn't {@code Intangible} — players and collidable mobs,
 * never dropped items. That is exactly the broadphase native projectile collision uses,
 * so projectile hit-detection and most AoE should take this scope (one query, no items).
 * {@link Scope#Items} adds the dropped-item tree for the rare ability that wants to move
 * loot; {@link Scope#All} unions both.
 *
 * <p>Like the engine selector this borrows a per-thread result list, so the {@code consumer}
 * must not start another scan while iterating (copy into your own list first if it might).
 */
public final class EntityScan
{
    public enum Scope
    {
        /** Players + collidable mobs (the collision tree). Excludes dropped items. */
        Tangible,
        /** Dropped item entities only. */
        Items,
        /** Tangible bodies and dropped items. */
        All;

        public static final EnumCodec<Scope> CODEC = new EnumCodec<>(Scope.class);
    }

    private EntityScan() {}

    public static void nearby(ComponentAccessor<EntityStore> accessor, Vector3d center, double range, Scope scope,
                              Consumer<Ref<EntityStore>> consumer, @Nullable Predicate<Ref<EntityStore>> filter)
    {
        List<Ref<EntityStore>> results = collect(accessor, center, range, scope);
        for (Ref<EntityStore> ref : results)
        {
            if (ref != null && ref.isValid() && (filter == null || filter.test(ref))) consumer.accept(ref);
        }
    }

    /**
     * The zero-allocation form for hot per-tick callers: every valid in-range ref lands in
     * {@code out} (appended, not cleared), no capturing filter/consumer lambdas — apply any
     * per-candidate filtering inline at the call site.
     */
    public static void nearby(ComponentAccessor<EntityStore> accessor, Vector3d center, double range, Scope scope,
                              List<Ref<EntityStore>> out)
    {
        List<Ref<EntityStore>> results = collect(accessor, center, range, scope);
        for (int i = 0; i < results.size(); i++)
        {
            Ref<EntityStore> ref = results.get(i);
            if (ref != null && ref.isValid()) out.add(ref);
        }
    }

    private static List<Ref<EntityStore>> collect(ComponentAccessor<EntityStore> accessor, Vector3d center, double range, Scope scope)
    {
        List<Ref<EntityStore>> results = SpatialResource.getThreadLocalReferenceList();
        if (scope != Scope.Items)
        {
            accessor.getResource(CollisionModule.get().getTangibleEntitySpatialResourceType())
                .getSpatialStructure().collect(center, range, results);
        }
        if (scope != Scope.Tangible)
        {
            accessor.getResource(EntityModule.get().getItemSpatialResourceType())
                .getSpatialStructure().collect(center, range, results);
        }
        return results;
    }
}
