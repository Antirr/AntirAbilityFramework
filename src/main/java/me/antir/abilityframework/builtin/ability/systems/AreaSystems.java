package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.RefSystem;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Area;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerSignal;
import me.antir.abilityframework.builtin.ability.data.marker.Marks;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.constructEntity.area.AreaDefinition;
import me.antir.abilityframework.builtin.ability.data.query.sources.Aim;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Occupancy: who is standing in an {@link Area}, and what that costs them. Each area stores the tick
 * its next sweep is due, so an idle dome costs one compare per tick.
 */
public final class AreaSystems
{
    private static final ComponentType<EntityStore, Area> AREA_TYPE = Area.getComponentType();

    private AreaSystems() {}

    /**
     * Sweeps each due area, diffs the result against the previous set, and pays out the difference.
     * The spatial query runs once per sweep, which is why membership is snapshotted.
     */
    public static final class Sweep extends EntityTickingSystem<EntityStore>
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(AREA_TYPE, TransformComponent.getComponentType());
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Area area = chunk.getComponent(entityIdx, AREA_TYPE);
            if (area == null || area.released) return;

            AreaDefinition definition = area.definition();
            if (definition == null) return;

            long tick = store.getExternalData().getWorld().getTick();
            int tps = store.getExternalData().getWorld().getTps();

            area.restoreInterval(tick, tps);
            if (tick < area.nextSweepTick) return;
            area.nextSweepTick = tick + area.intervalTicks;

            TransformComponent transform = chunk.getComponent(entityIdx, TransformComponent.getComponentType());
            if (transform == null) return;

            Ref<EntityStore> self = chunk.getReferenceTo(entityIdx);
            sweep(commandBuffer, self, area, definition, new Vector3d(transform.getPosition()), tick, tps);
        }

        /**
         * One snapshot: gather, filter, diff, pay out, swap. Gathers to {@link Area#sweepRadius()} (the
         * tree takes one distance); {@link Area#contains} narrows and applies enter/leave hysteresis.
         */
        private static void sweep(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self,
                                  Area area, AreaDefinition definition, Vector3d centre, long tick, int tps)
        {
            area.swap();

            List<Ref<EntityStore>> found = new ArrayList<>();
            Aim.nearby(commandBuffer, centre, area.sweepRadius(), found);

            // The carrier is excluded unless asked for: the caster for an aura, the spawner for a
            // construct.
            Ref<EntityStore> owner = ownerOf(commandBuffer, self);

            AbilityContext ctx = null;

            for (int i = 0; i < found.size(); i++)
            {
                Ref<EntityStore> candidate = found.get(i);
                if (!candidate.isValid()) continue;
                if (!definition.includeOwner() && (isSame(candidate, owner) || isSame(candidate, self))) continue;

                UUID id = uuidOf(commandBuffer, candidate);
                if (id == null) continue;

                TransformComponent at = commandBuffer.getComponent(candidate, TransformComponent.getComponentType());
                if (at == null) continue;

                boolean wasInside = area.previous.containsKey(id);
                Vector3d p = new Vector3d(at.getPosition());
                if (!area.contains(p.x - centre.x, p.y - centre.y, p.z - centre.z, wasInside)) continue;

                // Require gates membership, not just the hooks, so a failing entity never appears in
                // Query.Inside. Context built lazily.
                if (definition.require() != null)
                {
                    if (ctx == null) ctx = AbilitySystems.contextOn(commandBuffer, self, Program.EMPTY, area.level, tick, tps);
                    if (!definition.require().test(ctx, candidate)) continue;
                }

                area.occupants.put(id, candidate);
            }

            payOut(commandBuffer, self, area, definition, tick, tps);
        }

        /**
         * Runs the three hooks over the difference between the two snapshots. Leave before enter, so an
         * entity crossing from one clashing domain into another loses the old mark before the new one.
         */
        private static void payOut(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self,
                                   Area area, AreaDefinition definition, long tick, int tps)
        {
            AbilityContext ctx = null;

            for (Map.Entry<UUID, Ref<EntityStore>> entry : area.previous.entrySet())
            {
                if (area.occupants.containsKey(entry.getKey())) continue;
                ctx = context(ctx, commandBuffer, self, area, tick, tps);
                fire(ctx, commandBuffer, self, definition.onLeave(), entry.getValue(), MarkerSignal.LEFT, tick, tps);
            }

            for (Map.Entry<UUID, Ref<EntityStore>> entry : area.occupants.entrySet())
            {
                if (area.previous.containsKey(entry.getKey())) continue;
                ctx = context(ctx, commandBuffer, self, area, tick, tps);
                fire(ctx, commandBuffer, self, definition.onEnter(), entry.getValue(), MarkerSignal.ENTERED, tick, tps);
            }

            if (definition.onStay().isEmpty()) return;
            for (Ref<EntityStore> occupant : area.occupants.values())
            {
                ctx = context(ctx, commandBuffer, self, area, tick, tps);
                fire(ctx, commandBuffer, self, definition.onStay(), occupant, -1, tick, tps);
            }
        }

        /**
         * Runs one hook with the carrier as caster and the occupant bound as target, and raises the
         * matching signal on the occupant.
         *
         * <ul>
         * <li>{@code beginTarget}/{@code endTarget}: one context serves every occupant, and restoring
         *     the previous binding keeps a looping hook from retargeting the rest.</li>
         * <li>The signal goes out even with no hook authored, so marks can react to being enclosed.</li>
         * </ul>
         */
        static void fire(AbilityContext ctx, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> self,
                         ActionList hook, @Nullable Ref<EntityStore> occupant, int signal, long tick, int tps)
        {
            if (occupant == null || !occupant.isValid()) return;

            if (!hook.isEmpty())
            {
                Ref<EntityStore> restore = ctx.beginTarget(occupant);
                try
                {
                    hook.run(ctx);
                }
                finally
                {
                    ctx.endTarget(restore);
                }
            }

            if (signal >= 0)
                Marks.raise(commandBuffer, occupant, tick, tps, SIGNAL.get().reset(signal, self, false));
        }

        /** The sweep's context, built on first need, so a sweep with nothing to pay out allocates nothing. */
        private static AbilityContext context(@Nullable AbilityContext existing, CommandBuffer<EntityStore> commandBuffer,
                                              Ref<EntityStore> self, Area area, long tick, int tps)
        {
            if (existing != null) return existing;
            AbilityContext ctx = AbilitySystems.contextOn(commandBuffer, self, Program.EMPTY, area.level, tick, tps);
            ctx.setPulseSeconds(area.intervalTicks / (float) Math.max(1, tps));
            return ctx;
        }
    }

    /**
     * Lifts every occupant's membership (runs {@code OnLeave}) when an area is removed. Driven off the
     * engine's removal hook so no despawn path can skip it; without it a collapsed domain would leave
     * its {@code OnEnter} effects (suppression) on people forever.
     */
    public static final class Release extends RefSystem<EntityStore>
    {
        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.of(AREA_TYPE);
        }

        @Override
        public void onEntityAdded(@Nonnull Ref<EntityStore> ref, @Nonnull AddReason reason,
                                  @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {}

        @Override
        public void onEntityRemove(@Nonnull Ref<EntityStore> ref, @Nonnull RemoveReason reason,
                                   @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Area area = store.getComponent(ref, AREA_TYPE);
            if (area == null || area.released || area.isEmpty()) return;

            AreaDefinition definition = area.definition();
            if (definition == null) return;

            // Flagged before the hooks run, so a nested despawn cannot release the area twice.
            area.released = true;

            long tick = store.getExternalData().getWorld().getTick();
            int tps = store.getExternalData().getWorld().getTps();

            AbilityContext ctx = AbilitySystems.contextOn(commandBuffer, ref, Program.EMPTY, area.level, tick, tps);
            for (Ref<EntityStore> occupant : area.occupants.values())
                Sweep.fire(ctx, commandBuffer, ref, definition.onLeave(), occupant, MarkerSignal.LEFT, tick, tps);

            area.occupants.clear();
            area.previous.clear();
        }
    }

    // ======================== SHARED ========================
    /** The signal instance a sweep reuses; {@code Marks.raise} does not keep it. */
    private static final ThreadLocal<MarkerSignal.Signal> SIGNAL = ThreadLocal.withInitial(MarkerSignal.Signal::new);

    /** Whose area this is: the construct's owner when there is one, otherwise the carrier itself. */
    @Nullable
    private static Ref<EntityStore> ownerOf(ComponentAccessor<EntityStore> access, Ref<EntityStore> self)
    {
        ConstructEntity construct = access.getComponent(self, ConstructEntity.getComponentType());
        if (construct != null && construct.isOwnerLive()) return construct.owner;
        return self;
    }

    @Nullable
    private static UUID uuidOf(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref)
    {
        UUIDComponent component = access.getComponent(ref, UUIDComponent.getComponentType());
        return component != null ? component.getUuid() : null;
    }

    private static boolean isSame(Ref<EntityStore> a, @Nullable Ref<EntityStore> b) {
        return b != null && b.isValid() && a.getIndex() == b.getIndex();
    }
}
