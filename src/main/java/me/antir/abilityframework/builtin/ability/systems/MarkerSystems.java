package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.ISystem;
import com.hypixel.hytale.component.system.RefChangeSystem;
import com.hypixel.hytale.component.system.RefSystem;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathSystems;
import com.hypixel.hytale.server.core.modules.entity.damage.RespawnSystems;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.markers.IMarker;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerLifetime;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Set;

/**
 * Lifecycle systems behind a marker component. Each family is generic over the marker type and takes
 * its {@link ComponentType} in the constructor; {@link #install} wires the subset a
 * {@link MarkerLifetime} set asks for, called only from {@code AbilityModule.registerMarker}. Every
 * query is scoped to the marker type.
 */
public final class MarkerSystems
{
    private MarkerSystems() {}

    // ======================== INSTALLATION ========================
    /**
     * Registers the lifecycle systems {@code lifetime} asks for against an already-registered
     * marker component type.
     */
    public static <M extends IMarker> void install(@Nonnull ComponentRegistryProxy<EntityStore> entityRegistry, @Nonnull ComponentType<EntityStore, M> markerType, @Nonnull Set<MarkerLifetime> lifetime)
    {
        boolean purgeOnLoad = lifetime.contains(MarkerLifetime.PURGE_ON_LOAD);

        if (lifetime.contains(MarkerLifetime.REACT))
            registerPerType(entityRegistry, new Reactor<>(markerType, lifetime.contains(MarkerLifetime.REINSTALL)));
        // Boundary is the other half of REACT, and also carries out a purge.
        if (lifetime.contains(MarkerLifetime.REACT) || purgeOnLoad) registerPerType(entityRegistry, new Boundary<>(markerType, purgeOnLoad));
        if (lifetime.contains(MarkerLifetime.TICK)) registerPerType(entityRegistry, new Tick<>(markerType));
        if (lifetime.contains(MarkerLifetime.EXPIRE)) registerPerType(entityRegistry, new Expiry<>(markerType));
        if (lifetime.contains(MarkerLifetime.CLEAR_ON_DEATH)) registerPerType(entityRegistry, new Clear<>(markerType));
        // Derived, not declared: a reacting mark that survives death needs a respawn hook (see Respawn).
        if (lifetime.contains(MarkerLifetime.REACT) && !lifetime.contains(MarkerLifetime.CLEAR_ON_DEATH))
            registerPerType(entityRegistry, new Respawn<>(markerType));
    }

    /**
     * Registers one of many instances of a per-marker system class. {@code ComponentRegistry} rejects a
     * second instance of the same class, so this uses {@code bypassClassCheck}.
     *
     * <p>That flag is deprecated for removal, and its class-to-index entry is not removed on
     * unregister, so a live plugin reload (not a server shutdown) can unregister by a stale index. The
     * fallback, if the flag goes, is a named subclass per mark as the engine does.
     */
    @SuppressWarnings({"deprecation", "removal"})
    private static void registerPerType(@Nonnull ComponentRegistryProxy<EntityStore> entityRegistry, @Nonnull ISystem<EntityStore> system)
    {
        entityRegistry.registerSystem(system, true);
    }

    // ======================== REACTION ========================
    /**
     * The generic marker reactor: fans a marker component's add/remove out to its
     * {@link IMarker#onAttached}/{@link IMarker#onDetached} hooks. Covers only component add/remove on
     * an existing entity; a mark arriving or leaving with its carrier is {@link Boundary}'s half.
     */
    public static class Reactor<M extends IMarker> extends RefChangeSystem<EntityStore, M>
    {
        @Nonnull
        private final ComponentType<EntityStore, M> MARKER_COMPONENT_TYPE;
        @Nonnull
        private final Query<EntityStore> query;
        /** Whether replacing the mark runs the pair of hooks ({@link MarkerLifetime#REINSTALL}). */
        private final boolean reinstall;

        public Reactor(@Nonnull ComponentType<EntityStore, M> markerType, boolean reinstall)
        {
            this.MARKER_COMPONENT_TYPE = markerType;
            this.query = Archetype.of(markerType);
            this.reinstall = reinstall;
        }

        @Nonnull
        @Override
        public ComponentType<EntityStore, M> componentType() {
            return MARKER_COMPONENT_TYPE;
        }

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return query;
        }

        @Override
        public void onComponentAdded(@Nonnull Ref<EntityStore> ref, @Nonnull M marker, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            marker.onAttached(ref, store, commandBuffer);
        }

        @Override
        public void onComponentRemoved(@Nonnull Ref<EntityStore> ref, @Nonnull M marker, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            marker.onDetached(ref, store, commandBuffer);
        }

        /**
         * A mark replaced on an entity that already carried one ({@code putComponent} is add or
         * replace). Nothing by default; with {@link MarkerLifetime#REINSTALL} the old setup comes down
         * and the new one goes up, in that order.
         */
        @Override
        public void onComponentSet(@Nonnull Ref<EntityStore> ref, @Nullable M previous, @Nonnull M next, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            if (!this.reinstall) return;
            // Identity, not equality: re-putting the same instance is not a replacement.
            if (previous == next) return;

            if (previous != null) previous.onDetached(ref, store, commandBuffer);
            next.onAttached(ref, store, commandBuffer);
        }
    }

    // ======================== CARRIER BOUNDARY ========================
    /**
     * Fires {@link IMarker#onAttached}/{@link IMarker#onDetached} when the mark arrives or leaves with
     * its carrier entity, and optionally purges the mark on load.
     *
     * <p>Needed because engine dispatch is asymmetric (verified in {@code Store}):
     * {@code addEntity}/{@code removeEntity} (spawn, load, remove, unload) reach only
     * {@code RefSystem}, while {@code putComponent}/{@code removeComponent} reach only
     * {@code RefChangeSystem}. Without this, a persistent mark restored on relog never runs
     * {@code onAttached} and a mark on a despawning carrier never runs {@code onDetached}. The two
     * paths are disjoint, so nothing fires twice.
     *
     * <p>For {@code onDetached} authors: during entity removal the carrier ref is invalidated right
     * after this callback, so teardown must act on other entities with the {@code try*} buffer forms.
     */
    public static class Boundary<M extends IMarker> extends RefSystem<EntityStore>
    {
        @Nonnull
        private final ComponentType<EntityStore, M> MARKER_COMPONENT_TYPE;
        private final boolean purgeOnLoad;
        @Nonnull
        private final Query<EntityStore> query;

        public Boundary(@Nonnull ComponentType<EntityStore, M> markerType, boolean purgeOnLoad)
        {
            this.MARKER_COMPONENT_TYPE = markerType;
            this.purgeOnLoad = purgeOnLoad;
            this.query = Archetype.of(markerType);
        }

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return query;
        }

        @Override
        public void onEntityAdded(@Nonnull Ref<EntityStore> ref, @Nonnull AddReason reason, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            M marker = store.getComponent(ref, MARKER_COMPONENT_TYPE);
            if (marker == null) return;

            if (purgeOnLoad && reason == AddReason.LOAD)
            {
                // Removed without ever attaching. The Reactor still fires onDetached unpaired, so a
                // PURGE_ON_LOAD mark must keep onDetached idempotent.
                commandBuffer.tryRemoveComponent(ref, MARKER_COMPONENT_TYPE);
                return;
            }

            marker.onAttached(ref, store, commandBuffer);
        }

        @Override
        public void onEntityRemove(@Nonnull Ref<EntityStore> ref, @Nonnull RemoveReason reason, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            M marker = store.getComponent(ref, MARKER_COMPONENT_TYPE);
            if (marker == null) return;

            marker.onDetached(ref, store, commandBuffer);
        }
    }

    // ======================== RESPAWN ========================
    /**
     * Tells a mark that outlived its carrier's death that the carrier is back, so it can re-install
     * what the death stripped. A respawn touches no component, so no other marker hook fires, yet the
     * engine clears every entity effect (twice).
     *
     * <p>Installed for {@link MarkerLifetime#REACT} without {@link MarkerLifetime#CLEAR_ON_DEATH}.
     * Ordered after {@code RespawnSystems.ClearEntityEffectsRespawnSystem}, the second clear.
     */
    public static class Respawn<M extends IMarker> extends RespawnSystems.OnRespawnSystem
    {
        @Nonnull
        private static final Set<Dependency<EntityStore>> DEPENDENCIES =
            Set.of(new SystemDependency<>(Order.AFTER, RespawnSystems.ClearEntityEffectsRespawnSystem.class));

        @Nonnull
        private final ComponentType<EntityStore, M> MARKER_COMPONENT_TYPE;
        @Nonnull
        private final Query<EntityStore> query;

        public Respawn(@Nonnull ComponentType<EntityStore, M> markerType)
        {
            this.MARKER_COMPONENT_TYPE = markerType;
            this.query = Archetype.of(markerType);
        }

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return query;
        }

        @Nonnull
        @Override
        public Set<Dependency<EntityStore>> getDependencies() {
            return DEPENDENCIES;
        }

        /** A respawn is the {@code DeathComponent} coming off. */
        @Override
        public void onComponentRemoved(@Nonnull Ref<EntityStore> ref, @Nonnull DeathComponent death,
                                       @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            // Through the buffer: a mark queued for removal this pass is still in the store.
            M marker = commandBuffer.getComponent(ref, MARKER_COMPONENT_TYPE);
            if (marker == null) return;

            marker.onRespawn(ref, store, commandBuffer);
        }
    }

    // ======================== UPKEEP ========================
    /**
     * Drives {@link IMarker#onTick} for a mark with its own upkeep (a drain, a re-aim). Opt-in through
     * {@link MarkerLifetime#TICK}.
     */
    public static class Tick<M extends IMarker> extends EntityTickingSystem<EntityStore>
    {
        @Nonnull
        private final ComponentType<EntityStore, M> MARKER_COMPONENT_TYPE;
        @Nonnull
        private final Query<EntityStore> query;

        public Tick(@Nonnull ComponentType<EntityStore, M> markerType)
        {
            this.MARKER_COMPONENT_TYPE = markerType;
            this.query = Archetype.of(markerType);
        }

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return query;
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            M marker = archetypeChunk.getComponent(entityIdx, MARKER_COMPONENT_TYPE);
            if (marker == null) return;

            marker.onTick(deltaTime, archetypeChunk.getReferenceTo(entityIdx), store, commandBuffer);
        }
    }

    // ======================== EXPIRY ========================
    /**
     * Active expiry: a mark past {@link IMarker#expiryTick()} is removed, so {@link Reactor} fires
     * {@code onDetached} on time (a lazy read-site check would leave a suppressor suppressing).
     * Staggered by entity index over {@value #SWEEP_INTERVAL_TICKS} ticks.
     */
    public static class Expiry<M extends IMarker> extends EntityTickingSystem<EntityStore>
    {
        private static final int SWEEP_INTERVAL_TICKS = 10;

        @Nonnull
        private final ComponentType<EntityStore, M> MARKER_COMPONENT_TYPE;
        @Nonnull
        private final Query<EntityStore> query;

        public Expiry(@Nonnull ComponentType<EntityStore, M> markerType)
        {
            this.MARKER_COMPONENT_TYPE = markerType;
            this.query = Archetype.of(markerType);
        }

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return query;
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            long tick = store.getExternalData().getWorld().getTick();
            if ((tick + entityIdx) % SWEEP_INTERVAL_TICKS != 0) return;

            M marker = archetypeChunk.getComponent(entityIdx, MARKER_COMPONENT_TYPE);
            if (marker == null || !marker.expired(tick)) return;

            // tryRemove: a removal queued this tick (gameplay code, or Clear on a death) is invisible to
            // this read, and a second remove throws "Archetype doesn't contain ComponentType!".
            commandBuffer.tryRemoveComponent(archetypeChunk.getReferenceTo(entityIdx), MARKER_COMPONENT_TYPE);
        }
    }

    // ======================== DEATH ========================
    /**
     * Clears the mark the instant its carrier dies ({@link DeathComponent} added). Removal is by the
     * concrete {@link ComponentType}: storage is keyed per type, so a base-type entry would not reach
     * a subclass mark.
     */
    public static class Clear<M extends IMarker> extends DeathSystems.OnDeathSystem
    {
        @Nonnull
        private final ComponentType<EntityStore, M> MARKER_COMPONENT_TYPE;
        @Nonnull
        private final Query<EntityStore> query;

        public Clear(@Nonnull ComponentType<EntityStore, M> markerType)
        {
            this.MARKER_COMPONENT_TYPE = markerType;
            this.query = Archetype.of(markerType);
        }

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return query;
        }

        @Override
        public void onComponentAdded(@Nonnull Ref<EntityStore> ref, @Nonnull DeathComponent death, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            // tryRemove, as in Expiry.
            commandBuffer.tryRemoveComponent(ref, MARKER_COMPONENT_TYPE);
        }
    }
}
