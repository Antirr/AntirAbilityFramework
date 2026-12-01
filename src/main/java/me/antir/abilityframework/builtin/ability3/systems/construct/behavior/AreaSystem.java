package me.antir.abilityframework.builtin.ability3.systems.construct.behavior;

import com.hypixel.hytale.component.*;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.modules.entitystats.asset.DefaultEntityStatTypes;
import me.antir.abilityframework.builtin.ability3.core.query.EntityScan;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.Area;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.runtime.Suspension;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ConstructActions;
import me.antir.abilityframework.builtin.ability3.component.construct.ConstructMakeup;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.core.shape.Shape;
import me.antir.abilityframework.builtin.ability3.component.resource.ConstructActionStage;
import me.antir.abilityframework.builtin.ability3.debug.AbilityDebug;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Snapshot + diff occupancy for Area constructs (design doc 8.7): runs at each area's
 * own interval (2–4 Hz typical), suspended by the ACTIONS channel. OnEnter/OnLeave run
 * with the crossing entity seeded; WhileInside runs once per snapshot with all current
 * occupants as the target buffer.
 */
public class AreaSystem extends EntityTickingSystem<EntityStore>
{
    @Nonnull
    private final ComponentType<EntityStore, Area> AREA_COMPONENT_TYPE = Area.getComponentType();
    /**
     * Opt-in fork/join ticking via the engine's own parallel path (forked command buffers,
     * deterministic merge) — the AbilityProjectileSystem pattern. The scan/diff runs on
     * workers; OnEnter/OnLeave/WhileInside are staged to the ConstructActionDrainSystem,
     * which runs them on the world thread later this same tick. Off by default,
     * experimental: toggle with /aaf bench parallel areas and validate with
     * /aaf bench comparec. Global across worlds.
     */
    private static volatile boolean parallelTicking;

    /**
     * Fork/join overhead beats the win above roughly this many live areas. Each area is far
     * heavier than a projectile (a KD-tree query per snapshot): benched 2026-07-05 at x4 with
     * 20k live, x2 with 10k, and still a measurable win at ~10 — so the floor is nominal, just
     * enough to skip forking a near-empty archetype.
     */
    private static final int PARALLEL_MIN_ENTITIES = 64;

    public static void setParallelTicking(boolean enabled)
    {
        parallelTicking = enabled;
    }

    public static boolean isParallelTicking() {
        return parallelTicking;
    }

    @Override
    public boolean isParallel(int archetypeChunkSize, int taskCount)
    {
        return parallelTicking
            && (archetypeChunkSize >= PARALLEL_MIN_ENTITIES || taskCount > 0)
            && useParallel(archetypeChunkSize, taskCount);
    }

    @Override
    public Query<EntityStore> getQuery() {
        return Archetype.of(Construct.getComponentType(), AREA_COMPONENT_TYPE);
    }

    @Override
    public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                     @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        Area area = archetypeChunk.getComponent(entityIdx, AREA_COMPONENT_TYPE);
        if (area == null) return;
        long tick = store.getExternalData().getWorld().getTick();
        if (tick < area.nextSnapshotTick()) return;

        Ref<EntityStore> construct = archetypeChunk.getReferenceTo(entityIdx);
        Suspension suspension = commandBuffer.getComponent(construct, Suspension.getComponentType());
        if (Suspension.suspends(suspension, Suspension.ACTIONS))
        {
            area.setNextSnapshotTick(tick + 1);
            return;
        }
        int tps = store.getExternalData().getWorld().getTps();
        int interval = area.snapshotTicks(tps, area.level());
        long next = tick + interval;
        if (!area.phased())
        {
            // One-time phase offset so sibling areas spawned the same tick (multi-area
            // domains, volleys) spread their snapshots across the interval instead of all
            // scanning on the same tick. First snapshot stays immediate (attach sets tick+1).
            next += ConstructMakeup.pulsePhase(construct.getIndex(), interval);
            area.markPhased();
        }
        area.setNextSnapshotTick(next);

        Shape shape = area.shape();
        if (shape == null || area.program() == null) return;

        TransformComponent transform = commandBuffer.getComponent(construct, TransformComponent.getComponentType());
        if (transform == null) return;

        Vector3d center = new Vector3d(transform.getPosition());

        // The honest occupancy envelope: the shape's own volume, centered where contains()
        // actually tests it — the construct's FEET position, no eye offset (unlike the
        // Sphere query, which is eye-anchored). World-thread mode only: debug packets from
        // forked workers are not worth the risk.
        if (!parallelTicking && AbilityDebug.enabled())
            shape.debugDraw(store.getExternalData().getWorld(), center,
                AbilityDebug.colorFor(construct.getIndex()));

        Construct tag = commandBuffer.getComponent(construct, Construct.getComponentType());
        Ref<EntityStore> owner = tag != null ? tag.owner(store) : null;

        Map<UUID, Ref<EntityStore>> previous = area.swapOccupants();
        List<Ref<EntityStore>> inside = area.insideScratch();

        EntityScan.nearby(commandBuffer, center, shape.maxDistanceFromOrigin(), EntityScan.Scope.Tangible, target ->
        {
            TransformComponent targetTransform = commandBuffer.getComponent(target, TransformComponent.getComponentType());
            if (targetTransform == null) return;

            Vector3d position = targetTransform.getPosition();
            if (!shape.contains(position.x - center.x, position.y - center.y, position.z - center.z)) return;
            // A corpse stops occupying: it falls out of the set so OnLeave fires and
            // sure-hits / WhileInside / volleys stop targeting it and its lingering VFX.
            if (!isAlive(commandBuffer, target)) return;

            UUIDComponent uuid = commandBuffer.getComponent(target, UUIDComponent.getComponentType());
            if (uuid == null) return;

            area.occupants().put(uuid.getUuid(), target);
            inside.add(target);
        },
target -> !AbilityContext.sameEntity(target, construct) && (area.includeOwner()
        || owner == null || !AbilityContext.sameEntity(target, owner)));

        // In parallel mode the hook lists can't run inline (they mutate other entities and
        // pull from the per-world unsynchronized context pool): stage them for the drain
        // system, which runs them on the world thread later this same tick.
        ConstructActionStage stage = parallelTicking
            ? commandBuffer.getResource(ConstructActionStage.getResourceType()) : null;

        for (Map.Entry<UUID, Ref<EntityStore>> entry : area.occupants().entrySet())
            if (previous.remove(entry.getKey()) == null)
            {
                if (stage != null) stage.stage(construct, area.program(), area.onEnter(), entry.getValue(), null);
                else ConstructActions.run(store, commandBuffer, construct, area.program(), area.onEnter(), entry.getValue());
            }

        for (Ref<EntityStore> left : previous.values())
            if (left != null && left.isValid())
            {
                if (stage != null) stage.stage(construct, area.program(), area.onLeave(), left, null);
                else ConstructActions.run(store, commandBuffer, construct, area.program(), area.onLeave(), left);
            }

        if (!inside.isEmpty() && !area.whileInside().isEmpty())
        {
            // Copied when staging: the scratch list is reused by this area's next snapshot.
            if (stage != null) stage.stage(construct, area.program(), area.whileInside(), null, new java.util.ArrayList<>(inside));
            else ConstructActions.runWithTargets(store, commandBuffer, construct, area.program(), area.whileInside(), inside);
        }
    }

    /** Alive = health stat &gt; 0; entities with no health stat (props/blocks) count as alive. */
    public static boolean isAlive(CommandBuffer<EntityStore> commands, Ref<EntityStore> ref)
    {
        EntityStatMap statMap = commands.getComponent(ref, EntityStatMap.getComponentType());
        if (statMap == null) return true;
        EntityStatValue health = statMap.get(DefaultEntityStatTypes.getHealth());
        return health == null || health.get() > 0.0f;
    }
}
