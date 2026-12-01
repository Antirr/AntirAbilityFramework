package me.antir.abilityframework.systems;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.RefChangeSystem;
import com.hypixel.hytale.component.system.RefSystem;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.protocol.FlyMode;
import com.hypixel.hytale.protocol.MovementSettings;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.movement.MovementManager;
import com.hypixel.hytale.server.core.entity.movement.MovementStatesComponent;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.modules.entity.player.PlayerMovementManagerSystems;
import com.hypixel.hytale.server.core.modules.entity.system.ModelSystems;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.components.FlightGrant;
import me.antir.abilityframework.components.MovementOverrides;
import me.antir.abilityframework.util.MovementSpeedUtil;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Set;

/**
 * What keeps a published movement bend true — the clock that ends a timed one, and the two answers
 * to the engine putting the settings back where it thinks they belong.
 *
 * <h2>The resets nobody announces</h2>
 * A player's live {@code MovementSettings} is rebuilt from config defaults by three engine paths,
 * none of which fires an event or asks anyone:
 * <ul>
 *   <li>{@code PlayerMovementManagerSystems.PostAssignmentSystem} on every entity add — first join,
 *       relog, world change;</li>
 *   <li>{@code GameModeTypeState} apply/unapply — the death and spectator gamemodes;</li>
 *   <li>{@code ModelSystems.PlayerUpdateMovementManager}, a change system on {@code ModelComponent}
 *       that fires on add, set AND remove, so ANY model swap resets movement.</li>
 * </ul>
 *
 * <p>The third is the one that bites hardest, and the reason an entity-add hook alone is not enough:
 * the wardrobe rebuilds a player's model during the add pass and installs it with a QUEUED
 * {@code putComponent}, so the model reset lands after every system ordered on the add — including a
 * resync ordered after {@code PostAssignmentSystem}, which it then undoes. Respawn is the same
 * sequence a tick or more later.
 *
 * <p>Both hooks answer with the same call, and it is safe from anywhere because
 * {@link MovementOverrides#apply} is absolute: it re-derives every field it owns from the defaults
 * rather than re-adding a remembered delta. The reset it is answering put those defaults back, which
 * is precisely the state that call assumes.
 */
public final class MovementSystems
{
    private MovementSystems() {}

    // ======================== EXPIRY ========================
    /**
     * Ends timed bends.
     *
     * <p>Only entities that actually carry a bend are in the query, which is almost none of them, and
     * a tick where nothing expired does no work beyond walking that entity's handful of rows.
     *
     * <h2>Why an empty record is not dropped</h2>
     * It is tempting — an entity with no rows sits in this query for the rest of the session doing
     * nothing. It is also a stuck-slow bug waiting to happen. A removal is QUEUED, so a bend
     * published later in the same tick would find the still-committed record through
     * {@code PendingAttach}, write and push the settings, and then have its row deleted by the flush:
     * the player is slowed, and nothing is left holding the slow to ever lift it. Ordering this
     * system relative to every possible publisher would trade one race for a constraint on where
     * anything may bend movement from. An idle record is a handful of bytes and a loop over zero
     * rows; that is the cheaper of the two by a wide margin.
     */
    public static final class Expire extends EntityTickingSystem<EntityStore>
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(MovementOverrides.getComponentType());
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            ComponentType<EntityStore, MovementOverrides> type = MovementOverrides.getComponentType();
            if (type == null) return;

            MovementOverrides overrides = chunk.getComponent(entityIdx, type);
            if (overrides == null) return;

            Ref<EntityStore> ref = chunk.getReferenceTo(entityIdx);
            long tick = store.getExternalData().getWorld().getTick();

            if (overrides.expire(tick)) overrides.apply(commandBuffer, ref, tick);
        }
    }

    // ======================== ENGINE RESETS ========================
    /** Re-applies whatever stands after the engine's own reset on an entity add. */
    public static final class Resync extends RefSystem<EntityStore>
    {
        private static final Query<EntityStore> QUERY =
            Query.and(MovementManager.getComponentType(), PlayerRef.getComponentType());

        private static final Set<Dependency<EntityStore>> DEPENDENCIES =
            Set.of(new SystemDependency<>(Order.AFTER, PlayerMovementManagerSystems.PostAssignmentSystem.class));

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return QUERY;
        }

        @Nonnull
        @Override
        public Set<Dependency<EntityStore>> getDependencies() {
            return DEPENDENCIES;
        }

        @Override
        public void onEntityAdded(@Nonnull Ref<EntityStore> ref, @Nonnull AddReason reason,
                                  @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            MovementOverrides.resync(commandBuffer, ref, store.getExternalData().getWorld().getTick());
        }

        @Override
        public void onEntityRemove(@Nonnull Ref<EntityStore> ref, @Nonnull RemoveReason reason,
                                   @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer) {}
    }

    /**
     * The same, after a model swap — which resets movement on add, set and remove alike, and is the
     * path that lands too late for {@link Resync} to have covered it.
     */
    public static final class ModelResync extends RefChangeSystem<EntityStore, ModelComponent>
    {
        private static final Query<EntityStore> QUERY = Query.and(PlayerRef.getComponentType());

        private static final Set<Dependency<EntityStore>> DEPENDENCIES =
            Set.of(new SystemDependency<>(Order.AFTER, ModelSystems.PlayerUpdateMovementManager.class));

        @Nonnull
        @Override
        public ComponentType<EntityStore, ModelComponent> componentType() {
            return ModelComponent.getComponentType();
        }

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return QUERY;
        }

        @Nonnull
        @Override
        public Set<Dependency<EntityStore>> getDependencies() {
            return DEPENDENCIES;
        }

        @Override
        public void onComponentAdded(@Nonnull Ref<EntityStore> ref, @Nonnull ModelComponent component,
                                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            resync(ref, store, commandBuffer);
        }

        @Override
        public void onComponentSet(@Nonnull Ref<EntityStore> ref, @Nullable ModelComponent oldComponent,
                                   @Nonnull ModelComponent newComponent, @Nonnull Store<EntityStore> store,
                                   @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            resync(ref, store, commandBuffer);
        }

        @Override
        public void onComponentRemoved(@Nonnull Ref<EntityStore> ref, @Nonnull ModelComponent component,
                                       @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            resync(ref, store, commandBuffer);
        }

        private static void resync(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer)
        {
            MovementOverrides.resync(commandBuffer, ref, store.getExternalData().getWorld().getTick());
        }
    }

    // ======================== FLIGHT ========================
    /**
     * Keeps a granted flight granted, and takes it back when the lease lapses.
     *
     * <p>The re-assert is the entire reason this system exists, and it is deliberately NOT built the
     * way the three systems above it are. {@link Resync} and {@link ModelResync} each hook one named
     * engine seam and are ordered against it; doing the same for flight would mean a third and a
     * fourth hook — the death gamemode is neither an entity add nor a model swap — and an unknown
     * number more the next time the engine gains a path that rebuilds {@code MovementSettings}.
     *
     * <p>So this compares the LIVE setting against the lease once a tick instead. It is correct
     * against a reset path nobody has discovered yet, it costs one component read and an enum compare
     * on the handful of entities actually flying, and the worst case for a reset landing between two
     * ticks is a single frame of falling. The override table cannot be driven this way — sixty float
     * fields with no cheap "is this still right" — but one enum can.
     *
     * <p>Ordered relative to nothing. It reads and writes only its own lease and the fly mode, which
     * the override table does not touch.
     */
    public static final class Flight extends EntityTickingSystem<EntityStore>
    {
        /** The {@link MovementOverrides} row flight publishes its speeds under. */
        public static final String SOURCE = "AafFlight";

        @Nonnull
        private final Query<EntityStore> query = FlightGrant.getComponentType();

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return query;
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            FlightGrant lease = chunk.getComponent(entityIdx, FlightGrant.getComponentType());
            if (lease == null) return;

            Ref<EntityStore> self = chunk.getReferenceTo(entityIdx);
            if (self == null) return;

            long tick = store.getExternalData().getWorld().getTick();
            if (tick >= lease.expiresTick)
            {
                revoke(commandBuffer, self);
                commandBuffer.tryRemoveComponent(self, FlightGrant.getComponentType());
                return;
            }

            MovementManager manager = commandBuffer.getComponent(self, MovementManager.getComponentType());
            if (manager == null) return;

            MovementSettings settings = manager.getSettings();
            // Something reset the struct out from under us. Re-granting is idempotent — setFlying
            // does nothing at all when the mode already matches — so on every undisturbed tick this
            // is one compare and no work.
            if (settings != null && settings.fly == FlyMode.Disabled) grant(commandBuffer, self, lease);
        }

        /**
         * Raises the fly mode and publishes the speeds.
         *
         * <p>Through {@code Player.setFlying} rather than by writing the struct and pushing packets by
         * hand. The engine's own call sets the mode, pushes {@code UpdateMovementSettings} through the
         * player's packet handler AND applies the saved movement state that actually turns flying ON.
         * Those are two separate things and the second is easy to leave out: granting the permission
         * alone produces a player who CAN fly but is not flying, which looks like the grant silently
         * failing.
         */
        public static void grant(@Nonnull ComponentAccessor<EntityStore> store, @Nonnull Ref<EntityStore> ref,
                                 @Nonnull FlightGrant lease)
        {
            Player player = flyer(store, ref);
            if (player == null) return;

            // The float fields go through the override table, which owns them. Only the FlyMode enum
            // is written directly, and only because the table does not model enums.
            MovementSpeedUtil.bend(SOURCE)
                .set("horizontalFlySpeed", lease.horizontalSpeed)
                .set("verticalFlySpeed", lease.verticalSpeed)
                .publish(store, ref);

            player.setFlying(ref, true, store);
        }

        /**
         * Puts the holder back on the ground and drops the speed row.
         *
         * <p>{@code setFlying(false)} restores the mode from {@code defaultSettings}, so a creative
         * player who could already fly keeps flying and a survival one stops — the lease gives back
         * exactly what it took rather than asserting a state of its own.
         */
        public static void revoke(@Nonnull ComponentAccessor<EntityStore> store, @Nonnull Ref<EntityStore> ref)
        {
            MovementSpeedUtil.clear(store, ref, SOURCE);

            Player player = flyer(store, ref);
            if (player == null) return;

            player.setFlying(ref, false, store);
        }

        /**
         * The subject as something that can be told it is flying, or null.
         *
         * <p>Both components, because {@code Player.setFlying} reads the movement states component and
         * dereferences it behind a bare {@code assert} — which is off in production, so a subject
         * carrying a {@code Player} without one is a null pointer on the world thread rather than a
         * failed check.
         */
        @Nullable
        private static Player flyer(ComponentAccessor<EntityStore> store, Ref<EntityStore> ref)
        {
            Player player = store.getComponent(ref, Player.getComponentType());
            if (player == null) return null;

            return store.getComponent(ref, MovementStatesComponent.getComponentType()) == null ? null : player;
        }

        /** Whether this entity is currently flying, and so is not simulating velocities it is sent. */
        public static boolean isFlying(@Nonnull ComponentAccessor<EntityStore> store, @Nonnull Ref<EntityStore> ref)
        {
            MovementStatesComponent states = store.getComponent(ref, MovementStatesComponent.getComponentType());
            return states != null && states.getMovementStates() != null && states.getMovementStates().flying;
        }
    }
}
