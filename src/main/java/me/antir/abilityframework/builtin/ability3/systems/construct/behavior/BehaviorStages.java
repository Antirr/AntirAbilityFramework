package me.antir.abilityframework.builtin.ability3.systems.construct.behavior;

import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.SystemGroup;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemGroupDependency;
import com.hypixel.hytale.component.system.ISystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ConstructBehavior;

import javax.annotation.Nonnull;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * The ordered stages a ticked construct-behavior can run in (design doc 8.8), realized as engine
 * {@code SystemGroup}s the same way the damage module realizes gather/filter/inspect. Each
 * {@link ConstructBehavior.Stage} is a group; a behavior's per-type system joins its stage's group,
 * and the groups are chained {@code Steer → Motion → PostMotion → Effect} by anchor systems (the
 * {@code DamageModule.OrderGatherFilter} pattern), so the engine's one topological sort lays them
 * out in that order without the groups themselves needing to know about each other.
 *
 * <p>{@code AbilityProjectileSystem} joins {@link #motion}, so a Steer behavior (Homing) always
 * runs before the projectile integrates, and a PostMotion behavior (Orbit) always runs after
 * FollowOwner in Motion — the two orderings the design calls for, for free from the stage a
 * behavior declares.
 */
public final class BehaviorStages
{
    private static SystemGroup<EntityStore> steer;
    private static SystemGroup<EntityStore> motion;
    private static SystemGroup<EntityStore> postMotion;
    private static SystemGroup<EntityStore> effect;

    /** Behavior class → its ticking system class, for {@code runsAfter}/{@code runsBefore} edges. */
    static final Map<Class<?>, Class<? extends ISystem<EntityStore>>> SYSTEM_BY_BEHAVIOR = new HashMap<>();

    private BehaviorStages() {}

    /** Creates the four stage groups; call once in plugin setup before registering behavior systems. */
    public static void init(ComponentRegistryProxy<EntityStore> proxy)
    {
        steer = proxy.registerSystemGroup();
        motion = proxy.registerSystemGroup();
        postMotion = proxy.registerSystemGroup();
        effect = proxy.registerSystemGroup();
        SYSTEM_BY_BEHAVIOR.clear();
    }

    public static SystemGroup<EntityStore> groupFor(ConstructBehavior.Stage stage)
    {
        return switch (stage)
        {
            case Steer -> steer;
            case Motion -> motion;
            case PostMotion -> postMotion;
            case Effect -> effect;
        };
    }

    public static SystemGroup<EntityStore> motion() {
        return motion;
    }

    /**
     * The anchor systems that chain the stages; register all of these alongside the behavior systems.
     * One distinct class per link — the engine rejects a second instance of the same system class, so
     * the three chain edges can't share a class.
     */
    public static ISystem<EntityStore>[] chain()
    {
        @SuppressWarnings("unchecked")
        ISystem<EntityStore>[] anchors = new ISystem[] {
            new SteerBeforeMotion(),
            new MotionBeforePostMotion(),
            new PostMotionBeforeEffect()
        };
        return anchors;
    }

    /** Pins {@code after} to run before {@code before} — one edge in the stage chain. */
    private abstract static class StageChain implements ISystem<EntityStore>
    {
        private final Set<Dependency<EntityStore>> dependencies;

        StageChain(SystemGroup<EntityStore> after, SystemGroup<EntityStore> before)
        {
            dependencies = Set.of(
                new SystemGroupDependency<>(Order.AFTER, after),
                new SystemGroupDependency<>(Order.BEFORE, before));
        }

        @Nonnull
        @Override
        public Set<Dependency<EntityStore>> getDependencies() {
            return dependencies;
        }
    }

    private static final class SteerBeforeMotion extends StageChain
    {
        SteerBeforeMotion() { super(steer, motion); }
    }

    private static final class MotionBeforePostMotion extends StageChain
    {
        MotionBeforePostMotion() { super(motion, postMotion); }
    }

    private static final class PostMotionBeforeEffect extends StageChain
    {
        PostMotionBeforeEffect() { super(postMotion, effect); }
    }
}
