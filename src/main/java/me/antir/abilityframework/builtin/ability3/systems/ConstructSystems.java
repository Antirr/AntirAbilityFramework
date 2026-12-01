package me.antir.abilityframework.builtin.ability3.systems;

import com.hypixel.hytale.component.*;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EcsEvent;
import com.hypixel.hytale.component.system.HolderSystem;
import com.hypixel.hytale.component.system.RefSystem;
import com.hypixel.hytale.component.system.WorldEventSystem;
import com.hypixel.hytale.component.system.tick.TickingSystem;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.*;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.component.runtime.Suspension;
import me.antir.abilityframework.builtin.ability3.component.construct.BehaviorRegistry;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.construct.ConstructMakeup;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.*;
import me.antir.abilityframework.builtin.ability3.core.program.ConstructProgram;
import me.antir.abilityframework.builtin.ability3.core.spawn.OwnerLostPolicy;
import me.antir.abilityframework.builtin.ability3.core.spawn.SpawnStrategies;
import me.antir.abilityframework.builtin.ability3.data.asset.ConstructDefinitions;
import me.antir.abilityframework.builtin.ability3.component.resource.ConstructActionStage;
import me.antir.abilityframework.builtin.ability3.systems.construct.behavior.AreaSystem;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class ConstructSystems
{
    @Nonnull
    private static final ComponentType<EntityStore, Construct> CONSTRUCT_COMPONENT_TYPE = Construct.getComponentType();

    /**
     * The construct's holder-level lifecycle (design doc 8.8), keyed off the {@link Construct}
     * identity component so it applies to EVERY spawn path — SpawnConstruct stays lightweight
     * (base entity + per-cast extras) and everything the ASSET declares attaches here:
     *
     * <ul>
     * <li><b>Behaviors:</b> the asset's declared set instantiates in front of whatever
     * per-cast behaviors the spawner composed (unless the spawner already included them —
     * the projectile path does); every instance then gets its {@code onAttach} hook to
     * install dedicated-system components.</li>
     * <li><b>Makeup:</b> Area/Reservoir/BlockStructure/initial Data/OnHitBy attach from the
     * asset when the spawner didn't supply them.</li>
     * <li><b>Lifecycle:</b> lifetime expiry (OnExpire then remove) and the OnTick heartbeat
     * ride a pausable Sequencer — unless a behavior {@code ownsLifecycle()} (Barrier,
     * Projectile), whose dedicated system runs its own.</li>
     * <li><b>Remove:</b> every behavior instance gets its {@code onRemoved} teardown hook,
     * whatever attached it.</li>
     * </ul>
     */
    public static final class BuilderSystem extends HolderSystem<EntityStore>
    {
        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(CONSTRUCT_COMPONENT_TYPE);
        }

        @Override
        public void onEntityAdd(@Nonnull Holder<EntityStore> holder, @Nonnull AddReason reason, @Nonnull Store<EntityStore> store)
        {
            Construct construct = holder.getComponent(CONSTRUCT_COMPONENT_TYPE);
            if (construct == null) return;
            ConstructProgram program = construct.assetId.isEmpty() ? null : ConstructDefinitions.get(construct.assetId);
            if (program == null) return;

            attachBehaviors(holder, store, construct, program);
            attachAssetMakeup(holder, store, construct, program);
        }

        /**
         * Attaches the asset's behavior components for any type the spawner didn't already put on (so
         * per-cast behaviors win on conflict), then fans the {@code onAttach} hook over every behavior
         * now present. Barrier is a real component now — attached here, and its {@code onAttach} bakes
         * the dome (design doc docs/barrier-construct-refactor.md §3). A bake-only prototype with no
         * component type (SureHit) is skipped — it does its work through {@code bake}, not as a component.
         */
        private static void attachBehaviors(Holder<EntityStore> holder, Store<EntityStore> store, Construct construct, ConstructProgram program)
        {
            for (ConstructBehavior prototype : program.behaviors)
            {
                ComponentType<EntityStore, ? extends ConstructBehavior> type = BehaviorRegistry.typeOrNull(prototype.getClass());
                if (type != null && holder.getComponent(type) == null) BehaviorRegistry.attach(holder, prototype);
            }
            for (ComponentType<EntityStore, ? extends ConstructBehavior> type : BehaviorRegistry.all())
            {
                ConstructBehavior behavior = holder.getComponent(type);
                if (behavior != null) behavior.onAttach(holder, store, construct);
            }
        }

        private static void attachAssetMakeup(Holder<EntityStore> holder, Store<EntityStore> store, Construct construct, ConstructProgram program)
        {
            World world = store.getExternalData().getWorld();
            int level = Math.max(1, Math.min(construct.casterLevelAtSpawn, program.maxLevel));

            if (program.area != null && holder.getComponent(Area.getComponentType()) == null)
                ConstructMakeup.attachArea(holder, program.area, program.program, level, world.getTick());

            if (program.reservoir != null && holder.getComponent(Reservoir.getComponentType()) == null)
                ConstructMakeup.attachReservoir(holder, program.reservoir, program.program);

            if (program.blockStructure != null && holder.getComponent(BlockStructure.getComponentType()) == null)
            {
                TransformComponent transform = holder.getComponent(TransformComponent.getComponentType());
                if (transform != null)
                {
                    Vector3d position = transform.getPosition();
                    ConstructMakeup.attachBlockStructure(holder, program.blockStructure, world,
                        construct.owner(store), position.x, position.y, position.z);
                }
            }

            if (!program.initialData.isEmpty())
            {
                AbilityData data = holder.getComponent(AbilityData.getComponentType());
                if (data == null)
                {
                    data = new AbilityData();
                    holder.putComponent(AbilityData.getComponentType(), data);
                }
                // Asset values are the DEFAULTS: per-cast Capture/Data keys already present win.
                for (Map.Entry<String, Double> entry : program.initialData.entrySet())
                {
                    int keyIndex = DataKeys.intern(entry.getKey());
                    if (Double.isNaN(data.getNumber(keyIndex, Double.NaN)))
                        data.setNumber(keyIndex, entry.getValue());
                }
            }

            if (!program.onHitBy.isEmpty() && holder.getComponent(ConstructInteractions.getComponentType()) == null)
            {
                holder.putComponent(ConstructInteractions.getComponentType(), ConstructInteractions.of(program.program, program.onHitBy));
            }

            // Lifecycle: unless a behavior owns it (Barrier arms its own; Projectile arms lifetime in
            // its attach hook), lifetime expiry and the OnTick heartbeat ride a pausable Sequencer.
            if (program.ownsLifecycle) return;
            float lifetime = program.lifetimeSeconds.get(level);
            boolean hasTick = !program.onTick.isEmpty();
            if (lifetime <= 0.0f && !hasTick && !program.suspendable) return;

            Sequencer sequencer = holder.getComponent(Sequencer.getComponentType());
            if (sequencer == null)
            {
                sequencer = new Sequencer();
                holder.putComponent(Sequencer.getComponentType(), sequencer);
            }
            int tps = world.getTps();
            if (lifetime > 0.0f)
            {
                ConstructMakeup.scheduleLifetimeExpiry(sequencer, program.program, program.onExpire,
                        Math.max(1, Math.round(lifetime * tps)));
            }
            if (hasTick)
            {
                int interval = Math.max(1, Math.round(program.tickIntervalSeconds.get(level) * tps));
                // Phase-staggered first delay: siblings spawned the same tick pulse spread across
                // the interval instead of all on the same tick. The period stays exactly interval.
                int delay = interval + ConstructMakeup.pulsePhase(construct.rngSeed, interval);
                sequencer.scheduleRepeating(Suspension.ACTIONS, delay, interval,
                        (s, commandBuffer, self) ->
                                ConstructActions.run(s, commandBuffer, self, program.program, program.onTick, null));
            }
        }

        @Override
        public void onEntityRemoved(@Nonnull Holder<EntityStore> holder, @Nonnull RemoveReason reason, @Nonnull Store<EntityStore> store)
        {
            for (ComponentType<EntityStore, ? extends ConstructBehavior> type : BehaviorRegistry.all())
            {
                ConstructBehavior behavior = holder.getComponent(type);
                if (behavior != null) behavior.onRemoved(store, holder);
            }
        }
    }

    /**
     * Cascades a construct's removal onto the constructs it spawned ({@link Construct#children()}):
     * each child's {@link Construct#parentLostPolicy} decides whether it follows the parent out
     * (Desummon, the default) or keeps living (Continue — e.g. a shikigami that latched onto a
     * target). Constructs that never spawned anything exit on a null check.
     */
    public static final class CascadeSystem extends RefSystem<EntityStore>
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(CONSTRUCT_COMPONENT_TYPE);
        }

        @Override
        public void onEntityAdded(@Nonnull Ref<EntityStore> ref, @Nonnull AddReason reason,
                                  @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {}

        @Override
        public void onEntityRemove(@Nonnull Ref<EntityStore> ref, @Nonnull RemoveReason reason,
                                   @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Construct construct = store.getComponent(ref, CONSTRUCT_COMPONENT_TYPE);
            List<UUID> children = construct != null ? construct.children() : null;
            if (children == null) return;
            for (UUID uuid : children)
            {
                Ref<EntityStore> child = store.getExternalData().getRefFromUUID(uuid);
                if (child == null || !child.isValid()) continue;
                Construct childConstruct = store.getComponent(child, CONSTRUCT_COMPONENT_TYPE);
                if (childConstruct == null) continue;
                OwnerLostPolicy policy = SpawnStrategies.OWNER_LOST_POLICIES.get(childConstruct.parentLostPolicy);
                if (policy != null) policy.onOwnerLost(store, commandBuffer, child);
            }
        }
    }

    /**
     * Runs construct action lists staged by parallel-mode systems (same tick, world thread).
     * Same TickingSystem + WorldEventSystem split as ProjectileActionDrainSystem: ticking
     * systems get no command buffer, so the drain dispatches one world event whose handler
     * does. Registered immediately after {@link AreaSystem} so parallel mode keeps
     * OnEnter/OnLeave/WhileInside in the same spot of the tick that sequential mode runs
     * them. Idle cost: one resource read and one isEmpty per tick.
     */
    public static class ActionDrainSystem extends TickingSystem<EntityStore>
    {
        @Nonnull
        private static final ResourceType<EntityStore, ConstructActionStage> CONSTRUCT_ACTION_STAGE_RESOURCE_TYPE = ConstructActionStage.getResourceType();

        /** Stateless marker; reused to keep the per-tick path allocation-free. */
        public static final class DrainEvent extends EcsEvent
        {
            static final DrainEvent INSTANCE = new DrainEvent();
        }

        @Override
        public void tick(float deltaTime, int systemIndex, @Nonnull Store<EntityStore> store)
        {
            ConstructActionStage stage = store.getResource(CONSTRUCT_ACTION_STAGE_RESOURCE_TYPE);
            if (!stage.isEmpty()) store.invoke(DrainEvent.INSTANCE);
        }

        /** The command-buffer side of the drain. */
        public static class DrainEventSystem extends WorldEventSystem<EntityStore, DrainEvent>
        {
            public DrainEventSystem()
            {
                super(DrainEvent.class);
            }

            @Override
            public void handle(@Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull DrainEvent event)
            {
                ConstructActionStage.drain(store, commandBuffer, store.getResource(CONSTRUCT_ACTION_STAGE_RESOURCE_TYPE));
            }
        }
    }
}
