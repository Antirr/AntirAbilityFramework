package me.antir.abilityframework.builtin.ability7.core.status;

import com.hypixel.hytale.component.AddReason;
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

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Set;

/**
 * The systems behind each typed status, every one queried on that status's own component type, so an
 * entity that does not wear it is never visited. What gets installed is derived, never declared:
 *
 * <ul>
 * <li>{@link Hooks} and {@link Boundary}: always. Together they fire attach and detach on every route
 *     in and out (add, replace, remove, spawn, load, despawn, unload).</li>
 * <li>{@link Sweep}: for a {@link Status.Lapsing} status. Every tick, not staggered: readers already
 *     ignore a lapsed status, and the sweep is what makes {@code onDetached} run on time.</li>
 * <li>{@link Clear} for {@link Statuses.Lifetime#SESSION}, {@link Respawn} for {@link Statuses.Lifetime#KEEP}.</li>
 * </ul>
 *
 * <p>Replacing a status always detaches the old instance and attaches the new one (gen-4 made that an
 * opt-in, and a stun re-applied with the first stun's effects was the price).
 */
public final class StatusSystems
{
    private StatusSystems() {}

    static <S extends Status> void install(ComponentRegistryProxy<EntityStore> registry, StatusType<S> type)
    {
        ComponentType<EntityStore, S> ct = type.componentType();
        perType(registry, new Hooks<>(ct));
        perType(registry, new Boundary<>(ct));
        if (type.lapsing()) perType(registry, new Sweep<>(ct));
        if (type.lifetime() == Statuses.Lifetime.SESSION) perType(registry, new Clear<>(ct));
        else perType(registry, new Respawn<>(ct));
    }

    /**
     * One instance of a system class per status. The registry rejects a second instance of a class
     * unless the deprecated bypass is set; gen-4's markers rely on the same flag.
     */
    @SuppressWarnings({"deprecation", "removal"})
    private static void perType(ComponentRegistryProxy<EntityStore> registry, ISystem<EntityStore> system) {
        registry.registerSystem(system, true);
    }

    // ======================== ATTACH AND DETACH ========================
    /** Add, replace and remove on a live entity. */
    public static final class Hooks<S extends Status> extends RefChangeSystem<EntityStore, S>
    {
        private final ComponentType<EntityStore, S> type;

        Hooks(ComponentType<EntityStore, S> type) {
            this.type = type;
        }

        @Nonnull
        @Override
        public ComponentType<EntityStore, S> componentType() {
            return type;
        }

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return type;
        }

        @Override
        public void onComponentAdded(@Nonnull Ref<EntityStore> ref, @Nonnull S status, @Nonnull Store<EntityStore> store,
                                     @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            status.onAttached(ref, store, commandBuffer);
        }

        @Override
        public void onComponentSet(@Nonnull Ref<EntityStore> ref, @Nullable S previous, @Nonnull S next, @Nonnull Store<EntityStore> store,
                                   @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            // Identity: putting the same instance back is not a replacement.
            if (previous == next) return;
            if (previous != null) previous.onDetached(ref, store, commandBuffer);
            next.onAttached(ref, store, commandBuffer);
        }

        @Override
        public void onComponentRemoved(@Nonnull Ref<EntityStore> ref, @Nonnull S status, @Nonnull Store<EntityStore> store,
                                       @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            status.onDetached(ref, store, commandBuffer);
        }
    }

    /**
     * Arriving and leaving with the carrier. The engine reaches {@code RefSystem} on entity add and
     * remove and {@code RefChangeSystem} on component add and remove, never both, so nothing fires twice.
     */
    public static final class Boundary<S extends Status> extends RefSystem<EntityStore>
    {
        private final ComponentType<EntityStore, S> type;

        Boundary(ComponentType<EntityStore, S> type) {
            this.type = type;
        }

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return type;
        }

        @Override
        public void onEntityAdded(@Nonnull Ref<EntityStore> ref, @Nonnull AddReason reason, @Nonnull Store<EntityStore> store,
                                  @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            S status = store.getComponent(ref, type);
            if (status != null) status.onAttached(ref, store, commandBuffer);
        }

        @Override
        public void onEntityRemove(@Nonnull Ref<EntityStore> ref, @Nonnull RemoveReason reason, @Nonnull Store<EntityStore> store,
                                   @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            S status = store.getComponent(ref, type);
            if (status != null) status.onDetached(ref, store, commandBuffer);
        }
    }

    // ======================== LAPSING ========================
    /** Removes a lapsed status, so its {@code onDetached} runs the tick it lapses. */
    public static final class Sweep<S extends Status> extends EntityTickingSystem<EntityStore>
    {
        private final ComponentType<EntityStore, S> type;

        Sweep(ComponentType<EntityStore, S> type) {
            this.type = type;
        }

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return type;
        }

        @Override
        public void tick(float dt, int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                         @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            S status = chunk.getComponent(index, type);
            if (!(status instanceof Status.Lapsing l)) return;
            Ref<EntityStore> ref = chunk.getReferenceTo(index);
            // tryRemove: a removal already queued this tick is invisible to this read.
            if (l.lapsed(commandBuffer, ref, store.getExternalData().getWorld().getTick())) commandBuffer.tryRemoveComponent(ref, type);
        }
    }

    // ======================== DEATH ========================
    /** {@link Statuses.Lifetime#SESSION}: gone the moment the carrier dies. */
    public static final class Clear<S extends Status> extends DeathSystems.OnDeathSystem
    {
        private final ComponentType<EntityStore, S> type;

        Clear(ComponentType<EntityStore, S> type) {
            this.type = type;
        }

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return type;
        }

        @Override
        public void onComponentAdded(@Nonnull Ref<EntityStore> ref, @Nonnull DeathComponent death, @Nonnull Store<EntityStore> store,
                                     @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            commandBuffer.tryRemoveComponent(ref, type);
        }
    }

    /**
     * {@link Statuses.Lifetime#KEEP}: told when the carrier is back. After the engine's second effect
     * clear, so what {@link Status#onRespawn} re-applies stays on.
     */
    public static final class Respawn<S extends Status> extends RespawnSystems.OnRespawnSystem
    {
        private static final Set<Dependency<EntityStore>> DEPENDENCIES =
            Set.of(new SystemDependency<>(Order.AFTER, RespawnSystems.ClearEntityEffectsRespawnSystem.class));

        private final ComponentType<EntityStore, S> type;

        Respawn(ComponentType<EntityStore, S> type) {
            this.type = type;
        }

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return type;
        }

        @Nonnull
        @Override
        public Set<Dependency<EntityStore>> getDependencies() {
            return DEPENDENCIES;
        }

        @Override
        public void onComponentRemoved(@Nonnull Ref<EntityStore> ref, @Nonnull DeathComponent death, @Nonnull Store<EntityStore> store,
                                       @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            // Through the buffer: a status queued for removal this pass is still in the store.
            S status = commandBuffer.getComponent(ref, type);
            if (status != null) status.onRespawn(ref, store, commandBuffer);
        }
    }
}
