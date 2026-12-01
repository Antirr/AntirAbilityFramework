package me.antir.abilityframework.builtin.ability3.component.resource;

import com.hypixel.hytale.component.Resource;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Per-cast hit dedup: a single cast's many projectiles (a Dismantle cross/grid is ONE
 * castId across every slash) should strike each entity at most once. The first slash to
 * reach an entity records it here; the rest skip via the OncePerCast condition. Without
 * this, overlapping slashes multi-hit — stacking damage AND queuing duplicate
 * KnockbackComponent adds in one tick, which crashes the world thread on flush.
 *
 * <p>Bounded to the most recent {@value #MAX_CASTS} casts (eldest evicted) so it never
 * grows unbounded; a finished cast's set is harmless dead weight until it ages out.
 */
public class CastHitRegistry implements Resource<EntityStore>
{
    private static final int MAX_CASTS = 256;

    private final LinkedHashMap<Long, Set<Integer>> byCast = new LinkedHashMap<>(64, 0.75f, false)
    {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Set<Integer>> eldest) {
            return size() > MAX_CASTS;
        }
    };

    public static ResourceType<EntityStore, CastHitRegistry> getResourceType() {
        return AbilitiesModule.castHitRegistryType();
    }

    /** True the first time this cast strikes this entity; false on every later hit (skip it). */
    public boolean firstHit(long castId, int entityIndex)
    {
        Set<Integer> hit = byCast.computeIfAbsent(castId, k -> new HashSet<>());
        return hit.add(entityIndex);
    }

    @Override
    public Resource<EntityStore> clone() {
        return new CastHitRegistry();
    }
}
