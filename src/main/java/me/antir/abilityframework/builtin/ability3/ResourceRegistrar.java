package me.antir.abilityframework.builtin.ability3;

import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.api.cast.CastDispatch;
import me.antir.abilityframework.builtin.ability3.component.resource.*;
import me.antir.abilityframework.builtin.ability3.core.runner.RunnerService;
import me.antir.abilityframework.builtin.ability3.data.AbilityContextPool;
import me.antir.abilityframework.builtin.ability3.debug.bench.BenchState;

/**
 * The module's per-world resources — the shared scratch and registries a system reaches for
 * instead of holding a thread-local or a static.
 *
 * <p>Package-private plumbing for {@link AbilitiesModule}, which stays the one public front door:
 * the {@code AbilitiesModule.xxxType()} accessors read these fields directly.
 */
final class ResourceRegistrar
{
    static ResourceType<EntityStore, AbilityScheduler> scheduler;
    static ResourceType<EntityStore, RunnerService> runnerService;
    static ResourceType<EntityStore, CastDispatch> castDispatch;
    static ResourceType<EntityStore, AbilityContextPool> contextPool;
    static ResourceType<EntityStore, CastHitRegistry> castHitRegistry;
    static ResourceType<EntityStore, ChunkCache> chunkCache;
    static ResourceType<EntityStore, PendingComponents> pendingComponents;
    static ResourceType<EntityStore, ConstructActionStage> constructActionStage;
    static ResourceType<EntityStore, CombatContributionRegistry> combatContributionRegistry;
    static ResourceType<EntityStore, ClashLedger> clashLedger;
    static ResourceType<EntityStore, BenchState> benchState;

    private ResourceRegistrar() {}

    static void register(ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        contextPool = entityRegistry.registerResource(AbilityContextPool.class, AbilityContextPool::new);
        runnerService = entityRegistry.registerResource(RunnerService.class, RunnerService::new);
        // The cast-handler phase walk's per-world state (one reusable event, one re-entrancy set):
        // a resource for the same reason the pools are, not a thread-local.
        castDispatch = entityRegistry.registerResource(CastDispatch.class, CastDispatch::new);
        scheduler = entityRegistry.registerResource(AbilityScheduler.class, AbilityScheduler::new);
        constructActionStage = entityRegistry.registerResource(ConstructActionStage.class, ConstructActionStage::new);
        chunkCache = entityRegistry.registerResource(ChunkCache.class, ChunkCache::new);
        castHitRegistry = entityRegistry.registerResource(CastHitRegistry.class, CastHitRegistry::new);
        pendingComponents = entityRegistry.registerResource(PendingComponents.class, PendingComponents::new);
        combatContributionRegistry = entityRegistry.registerResource(CombatContributionRegistry.class, CombatContributionRegistry::new);
        clashLedger = entityRegistry.registerResource(ClashLedger.class, ClashLedger::new);
        benchState = entityRegistry.registerResource(BenchState.class, BenchState::new);
    }
}
