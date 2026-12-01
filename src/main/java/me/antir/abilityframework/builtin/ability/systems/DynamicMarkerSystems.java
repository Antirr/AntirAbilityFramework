package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.SystemGroup;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageModule;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathSystems;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.systems.DamageMitigationSystem;
import me.antir.abilityframework.builtin.ability.components.markers.DynamicMarkers;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerSignal;
import me.antir.abilityframework.builtin.ability.data.marker.Marks;
import me.antir.abilityframework.builtin.ability.data.reaction.Reactions;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.data.combat.CastProvenance;
import me.antir.abilityframework.data.combat.DamageChannel;
import me.antir.abilityframework.data.combat.DamageComposition;
import me.antir.abilityframework.components.PendingAttach;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Set;

/**
 * Upkeep for authored marks, and the bridges that turn engine events (damage dealt and taken, death)
 * into signals a mark can react to. Anything else a mark notices is a {@code { "Signal": ... }} raised
 * from an ability, so this stays a handful of systems.
 */
public final class DynamicMarkerSystems
{
    private static final com.hypixel.hytale.logger.HytaleLogger LOGGER =
        com.hypixel.hytale.logger.HytaleLogger.forEnclosingClass();

    /** Below this a facing vector is noise rather than a direction. */
    private static final double MIN_FACING_SQ = 1.0e-6;

    private DynamicMarkerSystems() {}

    /** Every marked entity; unmarked entities are never visited. */
    private static Query<EntityStore> marked() {
        return Archetype.of(DynamicMarkers.getComponentType());
    }

    public static void register(@Nonnull ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        entityRegistry.registerSystem(new Sweep());
        entityRegistry.registerSystem(new Dealt());
        entityRegistry.registerSystem(new Damaged());
        entityRegistry.registerSystem(new Died());
    }

    // ======================== UPKEEP ========================
    /**
     * Drops rows whose time has run out, and the component once the last one goes (its presence is what
     * the marker queries test). Staggered by entity index over {@value #SWEEP_INTERVAL_TICKS} ticks:
     * everything that reads a mark honours its deadline itself, so this is only housekeeping.
     */
    public static final class Sweep extends EntityTickingSystem<EntityStore>
    {
        private static final int SWEEP_INTERVAL_TICKS = 10;

        @Override
        public Query<EntityStore> getQuery() {
            return marked();
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            long tick = store.getExternalData().getWorld().getTick();
            int tps = store.getExternalData().getWorld().getTps();

            DynamicMarkers marks = chunk.getComponent(entityIdx, DynamicMarkers.getComponentType());
            if (marks == null) return;

            // Owed teardowns drain every tick, not on the interval, so an ended buff stops promptly.
            if (marks.hasEnded()) ended(marks, chunk.getReferenceTo(entityIdx), commandBuffer, tick, tps);

            if ((tick + entityIdx) % SWEEP_INTERVAL_TICKS != 0) return;

            // Re-stamp the clock so a save converts deadlines against a recent tick; otherwise a mark
            // would be written with its full original lifetime on every save.
            marks.stampClock(tick, tps);

            marks.sweep(tick);

            // Again after the sweep: it just queued the teardowns of the rows it expired.
            if (marks.hasEnded()) ended(marks, chunk.getReferenceTo(entityIdx), commandBuffer, tick, tps);

            if (!marks.isEmpty()) return;

            // tryRemove: a removal already queued on this buffer is invisible to this read.
            commandBuffer.tryRemoveComponent(chunk.getReferenceTo(entityIdx), DynamicMarkers.getComponentType());
        }
    }

    /**
     * Runs the teardown ({@code Ended} reaction) of every mark that just came off this entity. Not via
     * {@code Marks.raise}, which reads the live row: definition and level are captured at removal, which
     * also covers marks cleared in bulk by a death. No signal channels are carried.
     */
    private static void ended(DynamicMarkers marks, Ref<EntityStore> carrier,
                              CommandBuffer<EntityStore> commands, long tick, int tps)
    {
        for (DynamicMarkers.Ended owed : marks.drainEnded())
        {
            Program reaction = owed.def().reactionTo(MarkerSignal.ENDED);
            if (reaction == null || reaction.isEmpty()) continue;

            AbilityContext ctx = AbilitySystems.contextOn(commands, carrier, reaction,
                Math.max(1, owed.level()), tick, tps);
            if (AbilitySystems.run(ctx, reaction, 0))
            {
                LOGGER.atWarning().log("marker '%s': its Ended reaction parked, which a reaction cannot"
                    + " do; it is dropped", owed.def().name());
            }
        }
    }

    // ======================== DAMAGE ========================
    /**
     * The victim's marks hear {@code Damaged} and may change or cancel the hit. In the engine's filter
     * group, so a cancel lands before {@code ApplyDamage} moves health (a triggered cast could not). An
     * unmarked hit costs one lookup and one AND.
     */
    public static final class Damaged extends DamageEventSystem
    {
        /**
         * Every entity, not an archetype on the marker component: a mark applied this tick is only
         * queued, so "mark then hit" in one action list would miss. {@link Marks#listens} sees pending
         * attaches.
         */
        private static final Query<EntityStore> QUERY = Query.any();
        // The edge after Dealt is declared here: a dependency may only name an already-registered
        // system, and Dealt registers first.
        private static final Set<Dependency<EntityStore>> DEPENDENCIES =
            Set.of(new SystemDependency<>(Order.AFTER, Dealt.class),
                // After the defender's own resistances, so a reaction reads what the hit is worth
                // against this body. DamageMitigationSystem always exists (the plugin registers it).
                new SystemDependency<>(Order.AFTER, DamageMitigationSystem.class));

        @Nullable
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
        public SystemGroup<EntityStore> getGroup() {
            return DamageModule.get().getFilterDamageGroup();
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
        {
            if (damage.isCancelled()) return;
            react(store, commandBuffer, damage, chunk.getReferenceTo(entityIdx), attackerOf(damage),
                MarkerSignal.DAMAGED);
        }
    }

    /**
     * The attacker's marks hear {@code Dealt} and may change or cancel the hit. Runs before
     * {@link Damaged} (edge declared there), so an offensive mark amplifies and a defensive one then sees
     * the amplified number. The event is keyed on the victim, so the source is unwrapped first.
     */
    public static final class Dealt extends DamageEventSystem
    {
        private static final Query<EntityStore> QUERY = Query.any();

        @Nullable
        @Override
        public Query<EntityStore> getQuery() {
            return QUERY;
        }

        @Override
        public SystemGroup<EntityStore> getGroup() {
            return DamageModule.get().getFilterDamageGroup();
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
        {
            if (damage.isCancelled()) return;

            Ref<EntityStore> attacker = attackerOf(damage);
            if (attacker != null)
                react(store, commandBuffer, damage, attacker, chunk.getReferenceTo(entityIdx), MarkerSignal.DEALT);
        }
    }

    // ======================== DEATH ========================
    /**
     * The corpse's marks hear {@code Died} and the killer's hear {@code Killed}; then everything that
     * does not persist is cleared. One system so marks are asked before the death removes them. Not
     * cancellable: prevent the damage instead.
     */
    public static final class Died extends DeathSystems.OnDeathSystem
    {
        private static final Query<EntityStore> QUERY = Query.any();

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return QUERY;
        }

        @Override
        public void onComponentAdded(@Nonnull Ref<EntityStore> ref, @Nonnull DeathComponent death,
                                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            long tick = store.getExternalData().getWorld().getTick();
            int tps = store.getExternalData().getWorld().getTps();

            Damage fatal = death.getDeathInfo();
            Ref<EntityStore> killer = fatal != null ? attackerOf(fatal) : null;

            raiseDeath(store, commandBuffer, ref, killer, fatal, MarkerSignal.DIED, tick, tps);
            if (killer != null) raiseDeath(store, commandBuffer, killer, ref, fatal, MarkerSignal.KILLED, tick, tps);

            DynamicMarkers marks = PendingAttach.find(commandBuffer, ref, DynamicMarkers.getComponentType(), tick);
            if (marks == null || !marks.clearTemporary() || !marks.isEmpty()) return;

            commandBuffer.tryRemoveComponent(ref, DynamicMarkers.getComponentType());
        }

        /** Raises {@code Died} or {@code Killed} on {@code self}, with {@code other} on the far side. */
        private static void raiseDeath(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                       Ref<EntityStore> self, @Nullable Ref<EntityStore> other,
                                       @Nullable Damage fatal, int kind, long tick, int tps)
        {
            if (!Reactions.listens(commandBuffer, self, tick, tps, kind)) return;

            // A fresh signal per raise: a Died reaction can kill somebody, re-entering this system.
            MarkerSignal.Signal signal = new MarkerSignal.Signal().reset(kind, other, false);
            // The fatal blow's channels; a zero amount for a death with no blow (despawn, command).
            if (fatal != null) fill(signal, fatal, store, self, other);
            else signal.set(MarkerSignal.AMOUNT, 0.0f);
            Reactions.raise(commandBuffer, self, tick, tps, signal, fatal != null ? fatal.getDamageCauseIndex() : -1);
        }
    }

    // ======================== SHARED ========================
    /**
     * Asks {@code self}'s marks about a hit ({@code Damaged} or {@code Dealt}) with {@code other} on the
     * far side, and writes their verdict back onto the event.
     */
    private static void react(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Damage damage,
                              Ref<EntityStore> self, @Nullable Ref<EntityStore> other, int kind)
    {
        long tick = store.getExternalData().getWorld().getTick();
        int tps = store.getExternalData().getWorld().getTps();
        // Asked before anything is built, so an uninterested entity allocates nothing.
        if (!Reactions.listens(commandBuffer, self, tick, tps, kind)) return;

        MarkerSignal.Signal signal = new MarkerSignal.Signal().reset(kind, other, true);
        fill(signal, damage, store, self, other);

        if (Reactions.raise(commandBuffer, self, tick, tps, signal, damage.getDamageCauseIndex())) apply(signal, damage);
    }

    /** Whoever swung (the shooter for a projectile), or null for a hit with no living source. */
    @Nullable
    static Ref<EntityStore> attackerOf(Damage damage)
    {
        if (!(damage.getSource() instanceof Damage.EntitySource source)) return null;

        Ref<EntityStore> ref = source.getRef();
        return ref != null && ref.isValid() ? ref : null;
    }

    /**
     * Lets a host project fill extra damage-signal channels (read as {@code $Signal.Name}); the framework
     * spends four of the eight. Register with {@link #addSignalFiller}, mint channels with
     * {@code MarkerSignal.channel}. Runs after the framework's channels, before any reaction.
     */
    public interface SignalFiller
    {
        /**
         * @param self  the entity the signal is happening to: the victim for {@code Damaged}, the
         *              attacker for {@code Dealt}
         * @param other the other side
         */
        void fill(MarkerSignal.Signal signal, Damage damage, Store<EntityStore> store,
                  @Nullable Ref<EntityStore> self, @Nullable Ref<EntityStore> other);
    }

    /** Copy-on-write: read on every raised signal, written once at startup. */
    private static final java.util.List<SignalFiller> FILLERS = new java.util.concurrent.CopyOnWriteArrayList<>();

    public static void addSignalFiller(SignalFiller filler)
    {
        if (filler != null && !FILLERS.contains(filler)) FILLERS.add(filler);
    }

    /** Fills the channels a damage signal carries, then whatever a host project adds. */
    private static void fill(MarkerSignal.Signal signal, Damage damage, Store<EntityStore> store,
                             @Nullable Ref<EntityStore> self, @Nullable Ref<EntityStore> other)
    {
        signal.set(MarkerSignal.AMOUNT, damage.getAmount());
        signal.set(MarkerSignal.CAUSE, damage.getDamageCauseIndex());
        signal.set(MarkerSignal.PROJECTILE, damage.getSource() instanceof Damage.ProjectileSource ? 1.0f : 0.0f);
        signal.set(MarkerSignal.ANGLE, angleBetween(store, self, other));

        // Identity and origin ride as fields, not channels, leaving channels free for host projects.
        signal.provenance = CastProvenance.of(damage);
        signal.sourceKind = sourceKindOf(damage, signal.provenance);

        // The delivery channel comes from the composition: a technique's bolt and a bow's arrow are both
        // projectile sources.
        DamageComposition composition = DamageComposition.on(damage);
        signal.channel = composition != null ? composition.channel() : DamageChannel.ABSENT;

        for (SignalFiller filler : FILLERS)
            filler.fill(signal, damage, store, self, other);
    }

    /**
     * Which {@code SRC_*} bits describe this hit (bits, since one hit is several at once).
     * {@code ABILITY} vs {@code INTERACTION} splits entity sources by whether an ability stamped its
     * provenance, which the engine cannot tell apart.
     */
    private static int sourceKindOf(Damage damage, @Nullable CastProvenance provenance)
    {
        Damage.Source source = damage.getSource();
        int kind = MarkerSignal.SRC_NONE;

        if (source instanceof Damage.EntitySource)
        {
            kind |= MarkerSignal.SRC_ENTITY;
            kind |= provenance != null ? MarkerSignal.SRC_ABILITY : MarkerSignal.SRC_INTERACTION;
            // A projectile source is also an entity source; an ability's arrow is both.
            if (source instanceof Damage.ProjectileSource) kind |= MarkerSignal.SRC_PROJECTILE;
        }
        else if (source instanceof Damage.CommandSource) kind |= MarkerSignal.SRC_COMMAND;
        else if (source != null) kind |= MarkerSignal.SRC_ENVIRONMENT;

        return kind;
    }

    /**
     * Degrees between where {@code self} faces and where {@code other} stands; 0 dead ahead, 180 behind.
     * Not the engine's {@code Damage.HIT_ANGLE}, which is relative to the attacker's aim. 180 when either
     * side has no transform, so an angle-guarded mark does not fire.
     */
    static float angleBetween(Store<EntityStore> store, @Nullable Ref<EntityStore> self, @Nullable Ref<EntityStore> other)
    {
        if (self == null || other == null || !self.isValid() || !other.isValid()) return 180.0f;

        TransformComponent from = store.getComponent(self, TransformComponent.getComponentType());
        TransformComponent to = store.getComponent(other, TransformComponent.getComponentType());
        if (from == null || to == null) return 180.0f;

        Vector3d here = from.getPosition();
        Vector3d there = to.getPosition();
        if (here == null || there == null || from.getRotation() == null) return 180.0f;

        Vector3d facing = facingOf(store, self);
        return facing == null ? 180.0f : bearing(here, there, facing);
    }

    /**
     * The horizontal facing of {@code ref}, shared by the arc test and the debug drawer so they cannot
     * disagree.
     *
     * <p>{@link HeadRotation} first, body transform as fallback (as {@code MoveStates.facing} and
     * {@code Aim}): a player's body yaw swings toward their strafe. A vector avoids yaw conventions,
     * which disagree across the codebase.
     */
    @Nullable
    public static Vector3d facingOf(@Nonnull Store<EntityStore> store, @Nullable Ref<EntityStore> ref)
    {
        if (ref == null || !ref.isValid()) return null;

        TransformComponent transform = store.getComponent(ref, TransformComponent.getComponentType());
        Rotation3f rotation = transform == null ? null : transform.getRotation();
        float yaw = rotation == null ? Float.NaN : rotation.yaw();

        HeadRotation head = store.getComponent(ref, HeadRotation.getComponentType());
        if (head != null)
        {
            Vector3d look = new Vector3d(head.getDirection());
            look.y = 0.0;
            if (look.lengthSquared() >= MIN_FACING_SQ) return look.normalize();
        }

        // No head (NPC, construct): the measured convention, forward = (sin yaw, -cos yaw).
        if (Float.isNaN(yaw)) return null;
        return new Vector3d(Math.sin(yaw), 0.0, -Math.cos(yaw));
    }

    /**
     * How far off dead ahead {@code there} is, from {@code here} facing {@code facing}.
     *
     * <p>A transform's forward is {@code (sin yaw, -cos yaw)}: yaw 0 faces -Z (north), increasing toward
     * +X (east). Measured from the drawn guard wedge, not derived; {@code Rotation3f:381}'s
     * {@code atan2(-dx, -dz)} is not this convention. {@link #bearingDebug} prints the candidates.
     */
    private static float bearing(Vector3d here, Vector3d there, Vector3d facing)
    {
        double dx = there.x - here.x;
        double dz = there.z - here.z;
        double length = Math.sqrt(dx * dx + dz * dz);

        // Standing inside each other: count it as ahead.
        if (length < 1.0e-6) return 0.0f;

        // A dot product, which has no yaw or sign convention to get wrong.
        double cos = (dx * facing.x + dz * facing.z) / length;
        return (float) Math.toDegrees(Math.acos(Math.clamp(cos, -1.0, 1.0)));
    }

    /**
     * Every term of {@link #bearing} plus what the rejected conventions would answer, so one observation
     * at a known facing settles the convention.
     */
    public static String bearingDebug(Store<EntityStore> store, @Nullable Ref<EntityStore> self, @Nullable Ref<EntityStore> other)
    {
        if (self == null || other == null || !self.isValid() || !other.isValid()) return "no refs";

        TransformComponent from = store.getComponent(self, TransformComponent.getComponentType());
        TransformComponent to = store.getComponent(other, TransformComponent.getComponentType());
        if (from == null || to == null) return "no transform";

        Vector3d here = from.getPosition();
        Vector3d there = to.getPosition();
        Rotation3f rotation = from.getRotation();
        if (here == null || there == null || rotation == null) return "no position";

        double dx = there.x - here.x;
        double dz = there.z - here.z;
        float yaw = rotation.yaw();
        float deg = 180.0f / (float) Math.PI;

        // All four atan2 pairings, the live one named.
        return String.format("yaw=%.1f dx=%.2f dz=%.2f | mirrorZ(LIVE)=%.1f mirrorX=%.1f bothNeg=%.1f neither=%.1f",
            yaw * deg, dx, dz,
            Math.abs(wrap((float) Math.atan2(dx, -dz) - yaw)) * deg,
            Math.abs(wrap((float) Math.atan2(-dx, dz) - yaw)) * deg,
            Math.abs(wrap((float) Math.atan2(-dx, -dz) - yaw)) * deg,
            Math.abs(wrap((float) Math.atan2(dx, dz) - yaw)) * deg);
    }

    /** Folds an angle into [-pi, pi], so 350 degrees off is 10 degrees off. */
    private static float wrap(float radians)
    {
        float twoPi = (float) (Math.PI * 2.0);
        float wrapped = radians % twoPi;
        if (wrapped > Math.PI) wrapped -= twoPi;
        else if (wrapped < -Math.PI) wrapped += twoPi;
        return wrapped;
    }

    /** Writes a reaction's verdict back onto the engine event. */
    private static void apply(MarkerSignal.Signal signal, Damage damage)
    {
        if (signal.cancelled)
        {
            damage.setCancelled(true);
            return;
        }

        float amount = signal.get(MarkerSignal.AMOUNT);
        if (amount != damage.getAmount()) damage.setAmount(Math.max(0.0f, amount));
    }
}
