package me.antir.abilityframework.builtin.ability3.vfx;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.Color;
import com.hypixel.hytale.protocol.EntityPart;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.resource.AbilityScheduler;
import me.antir.abilityframework.builtin.ability3.core.WheelTask;
import me.antir.abilityframework.builtin.ability3.core.vfx.Vfx;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Toggleable, "infinite" model-attached auras built on top of finite particle systems.
 *
 * <p>The engine has no packet to stop a particle system already attached to a living entity,
 * so a continuous aura can't be a single infinite spawn. Instead each aura is a short, finite
 * system ({@code Aaf_Aura_Flame_White} runs ~1.6s) re-emitted on the {@link AbilityScheduler}
 * timing wheel a little faster than it ends — overlapping copies read as one continuous effect.
 * Stopping is then trivial and instant-feeling: drop the entry and in-flight wheel tasks stop
 * rescheduling, so the last copies simply fade out within the system's lifetime.
 *
 * <p>This is the re-emit toggle strategy. An anchor-entity strategy (attach to an invisible
 * entity removed to stop) gives a truly infinite system with a hard cut; it can slot in behind
 * the same {@link #start}/{@link #stop} surface later. Generations are globally monotonic so a
 * re-toggle never lets a stale wheel task resurrect a stopped aura.
 */
public final class Auras
{
    /** Re-emit cadence; kept just under the base aura system's LifeSpan so copies overlap seamlessly. */
    public static final float DEFAULT_PERIOD_SECONDS = 1.0f;

    private static final AtomicInteger SEQ = new AtomicInteger();
    private static final Map<UUID, Active> ACTIVE = new ConcurrentHashMap<>();

    private Auras()
    {
    }

    /** One live aura's parameters. {@code bone} null/empty = attach to the whole model. */
    public static final class Spec
    {
        public String systemId;
        public String bone;
        public EntityPart part = EntityPart.Self;
        public Color color;
        public float scale = 1.0f;
        public int periodTicks = 20;
        public double range = ParticleUtil.DEFAULT_PARTICLE_DISTANCE;
    }

    private static final class Active
    {
        final Spec spec;
        final int generation;

        Active(Spec spec, int generation)
        {
            this.spec = spec;
            this.generation = generation;
        }
    }

    public static boolean isActive(UUID uuid)
    {
        return ACTIVE.containsKey(uuid);
    }

    /** The system id of the entity's active aura, or null if none. */
    public static String activeSystem(UUID uuid)
    {
        Active active = ACTIVE.get(uuid);
        return active != null ? active.spec.systemId : null;
    }

    /**
     * Starts (or restarts) a re-emitting aura on {@code ref}, keyed by the entity's stable
     * {@code uuid}. Emits the first copy immediately so there's no startup delay, then hands off
     * to the wheel. Returns false only if the scheduler resource is unavailable.
     */
    public static boolean start(Store<EntityStore> store, long tick, Ref<EntityStore> ref, UUID uuid, Spec spec)
    {
        AbilityScheduler scheduler = store.getResource(AbilityScheduler.getResourceType());
        if (scheduler == null) return false;

        int generation = SEQ.incrementAndGet();
        ACTIVE.put(uuid, new Active(spec, generation));
        Vfx.emitModelParticle(store, ref, spec.systemId, spec.part, spec.bone, spec.color,
            spec.scale, null, false, false, spec.range, null);
        scheduler.scheduleIn(tick, spec.periodTicks, new ReEmitTask(ref, uuid, generation));
        return true;
    }

    /** Stops the entity's aura; the last in-flight copies fade out on their own. */
    public static boolean stop(UUID uuid)
    {
        return ACTIVE.remove(uuid) != null;
    }

    /** Re-emits while the aura is live, then reschedules itself; self-cancels when superseded/stopped. */
    private static final class ReEmitTask implements WheelTask
    {
        private final Ref<EntityStore> ref;
        private final UUID uuid;
        private final int generation;

        ReEmitTask(Ref<EntityStore> ref, UUID uuid, int generation)
        {
            this.ref = ref;
            this.uuid = uuid;
            this.generation = generation;
        }

        @Override
        public void run(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, long tick)
        {
            Active active = ACTIVE.get(uuid);
            if (active == null || active.generation != generation) return;
            if (ref == null || !ref.isValid()) {
                ACTIVE.remove(uuid);
                return;
            }

            Spec spec = active.spec;
            Vfx.emitModelParticle(commandBuffer, ref, spec.systemId, spec.part, spec.bone, spec.color,
                spec.scale, null, false, false, spec.range, null);

            AbilityScheduler scheduler = commandBuffer.getResource(AbilityScheduler.getResourceType());
            if (scheduler != null) {
                scheduler.scheduleIn(tick, spec.periodTicks, this);
            }
        }
    }
}
