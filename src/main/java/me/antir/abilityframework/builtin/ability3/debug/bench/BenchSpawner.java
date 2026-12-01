package me.antir.abilityframework.builtin.ability3.debug.bench;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.LaunchIntent;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ProjectileBehavior;
import me.antir.abilityframework.builtin.ability3.core.program.ConstructProgram;
import me.antir.abilityframework.builtin.ability3.core.spawn.ConstructSpawner;
import me.antir.abilityframework.data.XorShiftRandom;
import me.antir.abilityframework.builtin.ability3.data.asset.ConstructDefinitions;
import org.joml.Vector3d;

/**
 * Spawns benchmark constructs through the real {@link ConstructSpawner} (so the load exercises the
 * real spawn path, behaviors and makeup), with two deliberate differences: no NetworkId (10k spawn
 * packets froze the client) and Intangible (keeps them out of the entity spatial index — clustered
 * swarms otherwise return each other as sweep candidates, which is quadratic; they still QUERY the
 * index fine, so hits against real entities are exercised). Leaving {@code modelRng} unset also
 * means no model is resolved: pure simulation load. Everything is tagged into the "bench" group and
 * tracked in {@link BenchState} so clear is surgical. Seeded patterns make repeat runs (and
 * sequential-vs-parallel compare phases) spawn identically.
 */
public final class BenchSpawner
{
    public static final String GROUP = "bench";

    private BenchSpawner() {
    }

    /**
     * Works through ComponentAccessor so it is callable both from commands (Store,
     * immediate, outside processing) and from inside the tick (CommandBuffer, deferred)
     * — store-level adds throw "Store is currently processing!" from system context.
     *
     * @param pattern ring (horizontal circle, outward), rain (disc overhead, downward),
     *                or up (fountain, near-vertical).
     * @param speedOverride blocks/second; 0 uses the projectile definition's speed.
     * @return spawned count.
     */
    public static int spawn(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> owner, ConstructProgram def,
                            int count, String pattern, float speedOverride, long seed)
    {
        TransformComponent ownerTransform = accessor.getComponent(owner, TransformComponent.getComponentType());
        if (ownerTransform == null) return 0;
        ProjectileBehavior flight = def.behavior(ProjectileBehavior.class);
        if (flight == null) return 0;

        BenchState state = accessor.getResource(BenchState.getResourceType());
        UUIDComponent ownerUuid = accessor.getComponent(owner, UUIDComponent.getComponentType());

        Vector3d base = new Vector3d(ownerTransform.getPosition()).add(0.0, 1.6, 0.0);
        // Speed rides the LaunchIntent's scale, so an override is expressed relative to the definition.
        float speedScale = speedOverride > 0.0f ? speedOverride / flight.speed.get(1) : 1.0f;
        XorShiftRandom rng = new XorShiftRandom();
        rng.seed(seed);
        // Spawn shells grow with count so density (and so collision cost) stays comparable.
        double rainRadius = Math.max(6.0, Math.sqrt(count) * 0.4);
        double ringRadius = Math.max(1.5, Math.sqrt(count) * 0.25);

        Vector3d position = new Vector3d();
        Vector3d direction = new Vector3d();
        for (int i = 0; i < count; i++) {
            switch (pattern) {
                case "rain" -> {
                    double angle = rng.nextFloat() * Math.PI * 2.0;
                    double radius = Math.sqrt(rng.nextFloat()) * rainRadius;
                    position.set(base).add(Math.cos(angle) * radius, 25.0, Math.sin(angle) * radius);
                    direction.set(0.0, -1.0, 0.0);
                }
                case "up" -> {
                    position.set(base);
                    // Slight cone so the fountain spreads instead of stacking in one column.
                    direction.set((rng.nextFloat() - 0.5f) * 0.3, 1.0, (rng.nextFloat() - 0.5f) * 0.3).normalize();
                }
                default -> { // ring
                    double angle = Math.PI * 2.0 * i / count;
                    double dx = Math.cos(angle);
                    double dz = Math.sin(angle);
                    position.set(base).add(dx * ringRadius, 0.0, dz * ringRadius);
                    direction.set(dx, 0.0, dz);
                }
            }

            ConstructSpawner.Request request = new ConstructSpawner.Request();
            request.program = def;
            request.position.set(position);
            request.ownerUuid = ownerUuid != null ? ownerUuid.getUuid() : null;
            request.abilityId = GROUP;
            request.group = GROUP;
            request.level = 1;
            request.castId = seed ^ i;
            request.rngSeed = (int) rng.nextLong();
            request.networkId = false;
            request.intangible = true;
            request.launch = LaunchIntent.along(direction, speedScale, 0.0f);

            state.track(ConstructSpawner.spawn(accessor, request).ref());
        }
        return count;
    }

    /**
     * Spawns bare construct entities of an ASSET (bench_area, bench_orbiter): the same minimal
     * holder shape as the projectiles minus the ProjectileBehavior — ConstructAssetSystem attaches
     * whatever the asset declares (Area, Behaviors, lifetime Sequencer) exactly like a real
     * spawn, so the load exercises the real construct systems. Scattered uniformly in a disc so
     * area scans don't all query the same spot.
     *
     * @param radius scatter disc radius; 0 grows with count so density stays comparable.
     */
    public static int spawnConstructs(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> owner, String assetId,
                                      int count, double radius, long seed)
    {
        TransformComponent ownerTransform = accessor.getComponent(owner, TransformComponent.getComponentType());
        if (ownerTransform == null) return 0;

        BenchState state = accessor.getResource(BenchState.getResourceType());
        UUIDComponent ownerUuid = accessor.getComponent(owner, UUIDComponent.getComponentType());
        XorShiftRandom rng = new XorShiftRandom();
        rng.seed(seed);
        double scatter = radius > 0.0 ? radius : Math.max(8.0, Math.sqrt(count) * 0.8);
        Vector3d base = new Vector3d(ownerTransform.getPosition());

        ConstructProgram program = ConstructDefinitions.get(assetId);
        if (program == null) return 0;

        for (int i = 0; i < count; i++) {
            double angle = rng.nextFloat() * Math.PI * 2.0;
            double distance = Math.sqrt(rng.nextFloat()) * scatter;

            ConstructSpawner.Request request = new ConstructSpawner.Request();
            request.program = program;
            request.position.set(base.x + Math.cos(angle) * distance, base.y + 1.0, base.z + Math.sin(angle) * distance);
            request.ownerUuid = ownerUuid != null ? ownerUuid.getUuid() : null;
            request.abilityId = GROUP;
            request.group = GROUP;
            request.level = 1;
            request.castId = seed ^ i;
            request.rngSeed = (int) rng.nextLong();
            request.networkId = false;
            request.intangible = true;

            state.track(ConstructSpawner.spawn(accessor, request).ref());
        }
        return count;
    }
}
