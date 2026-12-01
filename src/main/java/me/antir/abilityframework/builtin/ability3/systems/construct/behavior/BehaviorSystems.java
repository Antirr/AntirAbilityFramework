package me.antir.abilityframework.builtin.ability3.systems.construct.behavior;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.SystemGroup;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.ISystem;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.runtime.Suspension;
import me.antir.abilityframework.builtin.ability3.component.construct.BehaviorRegistry;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ConstructBehavior;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ControlledBehavior;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.FollowLookBehavior;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.FollowOwnerBehavior;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.FreezeWhenSeenBehavior;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.HomingBehavior;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.OrbitBehavior;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.TetherBehavior;

import javax.annotation.Nonnull;
import java.util.HashSet;
import java.util.Set;

/**
 * The per-type ticking systems for the ticked construct behaviors (Homing, Orbit, ...). Each is its
 * own class because the engine keys system registration by class — one instance per type — which is
 * exactly what lets each query {@code Archetype.of(Construct, ThatBehavior)} and tick only the
 * constructs that carry it, instead of one system walking a behavior array on every construct.
 *
 * <p>System-backed behaviors (Projectile, Barrier, SureHit) get no system here: their {@code tick}
 * is a no-op and a dedicated system keyed on their runtime companion does the work.
 */
public final class BehaviorSystems
{
    private BehaviorSystems() {}

    /**
     * Base for a ticked behavior's system: query {@code Construct + B}, honor the BEHAVIORS
     * suspension channel, then tick the behavior instance. Placement in the tick is declared by the
     * behavior — its {@link ConstructBehavior#stage()} picks the SystemGroup, and its
     * {@code runsAfter}/{@code runsBefore} add edges to sibling behavior systems.
     */
    public abstract static class ConstructBehaviorSystem<B extends ConstructBehavior> extends EntityTickingSystem<EntityStore>
    {
        private final ComponentType<EntityStore, B> type;
        private final SystemGroup<EntityStore> group;
        private final ConstructBehavior prototype;
        private Set<Dependency<EntityStore>> dependencies;

        @SuppressWarnings("unchecked")
        protected ConstructBehaviorSystem(Class<B> behaviorClass)
        {
            this.type = (ComponentType<EntityStore, B>) BehaviorRegistry.typeOf(behaviorClass);
            this.prototype = newPrototype(behaviorClass);
            this.group = BehaviorStages.groupFor(prototype.stage());
            BehaviorStages.SYSTEM_BY_BEHAVIOR.put(behaviorClass, (Class<? extends ISystem<EntityStore>>) getClass());
        }

        private static ConstructBehavior newPrototype(Class<? extends ConstructBehavior> behaviorClass)
        {
            try { return behaviorClass.getDeclaredConstructor().newInstance(); }
            catch (ReflectiveOperationException e) { throw new IllegalStateException(behaviorClass.getName(), e); }
        }

        @Override
        public SystemGroup<EntityStore> getGroup() {
            return group;
        }

        /**
         * Built lazily on first sort: {@code runsAfter}/{@code runsBefore} name behavior CLASSES, and
         * every behavior system has registered its class into the map by the time the graph sorts, so
         * the target system classes resolve here even when this system was constructed first.
         */
        @Nonnull
        @Override
        @SuppressWarnings({"unchecked", "rawtypes"})
        public Set<Dependency<EntityStore>> getDependencies()
        {
            if (dependencies == null)
            {
                Set<Dependency<EntityStore>> deps = new HashSet<>();
                for (Class<?> after : prototype.runsAfter())
                {
                    Class<? extends ISystem<EntityStore>> sys = BehaviorStages.SYSTEM_BY_BEHAVIOR.get(after);
                    if (sys != null) deps.add(new SystemDependency(Order.AFTER, sys));
                }
                for (Class<?> before : prototype.runsBefore())
                {
                    Class<? extends ISystem<EntityStore>> sys = BehaviorStages.SYSTEM_BY_BEHAVIOR.get(before);
                    if (sys != null) deps.add(new SystemDependency(Order.BEFORE, sys));
                }
                // Steer runs before the projectile integrates via the stage chain: Steer's group is
                // ordered before Motion, and AbilityProjectileSystem joins Motion. A direct class edge
                // can't be used — the engine validates dependency targets at REGISTRATION time, and the
                // projectile system registers after these, so the edge would throw. Groups sidestep that
                // (they all exist from BehaviorStages.init before any system registers).
                dependencies = deps;
            }
            return dependencies;
        }

        @Override
        public Query<EntityStore> getQuery() {
            return com.hypixel.hytale.component.Archetype.of(Construct.getComponentType(), type);
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Ref<EntityStore> construct = archetypeChunk.getReferenceTo(entityIdx);
            if (Suspension.isSuspended(commandBuffer, construct, Suspension.BEHAVIORS)) return;
            B behavior = archetypeChunk.getComponent(entityIdx, type);
            if (behavior == null) return;
            behavior.tick(deltaTime, store, commandBuffer, construct);
        }
    }

    public static final class Homing extends ConstructBehaviorSystem<HomingBehavior>
    {
        public Homing() { super(HomingBehavior.class); }
    }

    public static final class Controlled extends ConstructBehaviorSystem<ControlledBehavior>
    {
        public Controlled() { super(ControlledBehavior.class); }
    }

    public static final class FollowOwner extends ConstructBehaviorSystem<FollowOwnerBehavior>
    {
        public FollowOwner() { super(FollowOwnerBehavior.class); }
    }

    public static final class Orbit extends ConstructBehaviorSystem<OrbitBehavior>
    {
        public Orbit() { super(OrbitBehavior.class); }
    }

    public static final class FollowLook extends ConstructBehaviorSystem<FollowLookBehavior>
    {
        public FollowLook() { super(FollowLookBehavior.class); }
    }

    public static final class FreezeWhenSeen extends ConstructBehaviorSystem<FreezeWhenSeenBehavior>
    {
        public FreezeWhenSeen() { super(FreezeWhenSeenBehavior.class); }
    }

    public static final class Tether extends ConstructBehaviorSystem<TetherBehavior>
    {
        public Tether() { super(TetherBehavior.class); }
    }
}
