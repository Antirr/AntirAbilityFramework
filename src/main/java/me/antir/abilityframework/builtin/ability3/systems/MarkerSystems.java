package me.antir.abilityframework.builtin.ability3.systems;

import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.RefChangeSystem;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathSystems;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.Marker.IMarker;
import me.antir.abilityframework.builtin.ability3.component.Marker.Marker;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.Set;

public class MarkerSystems
{
    /**
     * THE generic marker reactor: fans a marker component's add/remove out to its own
     * {@link IMarker#onAttached}/{@link IMarker#onDetached} hooks — the reaction lives ON
     * the marker, not in a bespoke per-technique system. The engine keys system
     * registration by Java {@code Class}, so each marker type still needs a distinct
     * class: register with an anonymous subclass per type,
     * {@code registerSystem(new MarkerSystems.Reactor<>(SimpleDomain.getComponentType()) {})}.
     */
    public static abstract class Reactor<M extends Marker> extends RefChangeSystem<EntityStore, M>
    {
        @Nonnull
        private final ComponentType<EntityStore, M> type;
        @Nonnull
        private final Query<EntityStore> query;

        protected Reactor(@Nonnull ComponentType<EntityStore, M> type)
        {
            this.type = type;
            this.query = Archetype.of(type);
        }

        @Nonnull
        @Override
        public ComponentType<EntityStore, M> componentType() {
            return type;
        }

        @Nonnull
        public Query<EntityStore> getQuery() {
            return query;
        }

        @Nonnull
        public Set<Dependency<EntityStore>> getDependencies() {
            return Set.of();
        }

        @Override
        public void onComponentAdded(@Nonnull Ref<EntityStore> ref, @Nonnull M component, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            component.onAttached(ref, store, commandBuffer);
        }

        @Override
        public void onComponentRemoved(@Nonnull Ref<EntityStore> ref, @Nonnull M component, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            component.onDetached(ref, store, commandBuffer);
        }

        @Override
        public void onComponentSet(@Nonnull Ref<EntityStore> ref, @Nullable M prev, @Nonnull M next, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {}
    }

    /**
     * Active marker expiry: a marker whose {@code expiryTick} passed is REMOVED (staggered,
     * ~every {@value #SWEEP_INTERVAL_TICKS} ticks per carrier), so its {@link Reactor} fires
     * {@code onDetached} and the reaction actually unwinds on time — before this sweep,
     * expiry was only a lazy read-site predicate, and a timed suppressor (ApplyTechnique
     * DurationSeconds) never lifted its suppression until removed explicitly. Scoped to the
     * union of marker archetypes, so unmarked entities are never touched.
     */
    public static final class ExpirySweep extends EntityTickingSystem<EntityStore>
    {
        private static final int SWEEP_INTERVAL_TICKS = 10;

        @Nonnull
        private final List<ComponentType<EntityStore, ? extends Marker>> markerTypes;
        @Nonnull
        private final Query<EntityStore> query;

        public ExpirySweep(@Nonnull List<ComponentType<EntityStore, ? extends Marker>> markerTypes)
        {
            if (markerTypes.isEmpty()) throw new IllegalArgumentException("ExpirySweep needs at least one marker type");
            this.markerTypes = List.copyOf(markerTypes);
            @SuppressWarnings("unchecked")
            Query<EntityStore>[] qs = this.markerTypes.toArray(new Query[0]);
            this.query = qs.length == 1 ? qs[0] : Query.or(qs);
        }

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

            Ref<EntityStore> ref = archetypeChunk.getReferenceTo(entityIdx);
            // The query is a union, so probe each type before touching it (see ClearOnDeath).
            for (ComponentType<EntityStore, ? extends Marker> markerType : markerTypes)
            {
                Marker marker = store.getComponent(ref, markerType);
                // tryRemove: the expiry read gates the sweep, but the removal itself must tolerate
                // the mark already being queued for removal elsewhere this tick (see ClearOnDeath).
                if (marker != null && marker.expired(tick))
                    commandBuffer.tryRemoveComponent(ref, markerType);
            }
        }
    }

    /**
     * Clears graduated markers the instant their carrier dies (the engine adds a DeathComponent),
     * so a domain's swarm stops drawing to a corpse and a respawn starts unmarked — the successor
     * to the retired {@code ArcaneDagonMarkDeathSystem} that cleared the whole marker bag.
     *
     * <p>ONE instance handles every mark. It reacts to {@link DeathComponent} — a single shared
     * type — so, unlike the reactor/expiry families that watch the marker type itself, it can carry
     * a <em>list</em> of marker types rather than needing one system per mark: the query is the union
     * of those types and the death callback removes each mark the carrier actually holds. This matters because the engine
     * keys system registration by Java {@code Class} ({@code ComponentRegistry.registerSystem} throws
     * "already registered" on a second instance of the same class), so a per-type-instance design
     * would collide on the second registration.
     *
     * <p>Note the removal is by concrete {@link ComponentType}, not by inheritance: ECS storage is
     * keyed per component type, so each subclass mark must appear in this list explicitly — a base
     * {@code Marker} entry would not reach a {@code SureHitMarker} column.
     */
    public static final class ClearOnDeath extends DeathSystems.OnDeathSystem
    {
        @Nonnull
        private final List<ComponentType<EntityStore, ? extends Marker>> markerTypes;
        @Nonnull
        private final Query<EntityStore> query;

        @SafeVarargs
        public ClearOnDeath(@Nonnull ComponentType<EntityStore, ? extends Marker>... markerTypes)
        {
            this(List.of(markerTypes));
        }

        public ClearOnDeath(@Nonnull List<ComponentType<EntityStore, ? extends Marker>> markerTypes)
        {
            if (markerTypes.isEmpty()) throw new IllegalArgumentException("MarkerDeathClearSystem needs at least one marker type");
            this.markerTypes = List.copyOf(markerTypes);
            // Union scope: any entity carrying any of these marks is an archetype we watch for death.
            @SuppressWarnings("unchecked")
            Query<EntityStore>[] qs = this.markerTypes.toArray(new Query[0]);
            this.query = qs.length == 1 ? qs[0] : Query.or(qs);
        }

        @Override
        public Query<EntityStore> getQuery() {
            return query;
        }

        @Nonnull
        @Override
        public ComponentType<EntityStore, DeathComponent> componentType() {
            return DeathComponent.getComponentType();
        }

        @Override
        public void onComponentAdded(@Nonnull Ref<EntityStore> ref, @Nonnull DeathComponent component, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            // The query is a union, so a carrier of one mark reaches here without the others.
            // tryRemoveComponent, not a probe + removeComponent: the probe reads LIVE store state
            // while the removal is deferred, so it cannot see another removal already queued in this
            // same buffer (a gameplay system clearing the same mark on the same death tick, or a
            // suppressor's onDetached dropping a bare carrier mark as it is consumed). Both pass the
            // probe, and the second consume throws "Archetype doesn't contain ComponentType!".
            for (ComponentType<EntityStore, ? extends Marker> markerType : markerTypes)
                commandBuffer.tryRemoveComponent(ref, markerType);
        }
    }
}
