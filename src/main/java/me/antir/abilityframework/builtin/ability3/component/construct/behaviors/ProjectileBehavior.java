package me.antir.abilityframework.builtin.ability3.component.construct.behaviors;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.*;
import com.hypixel.hytale.server.core.modules.projectile.component.Projectile;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.construct.ConstructFilter;
import me.antir.abilityframework.builtin.ability3.core.program.ConstructProgram;
import me.antir.abilityframework.builtin.ability3.core.shape.ShapeValue;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.asset.ConstructDefinitions;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.component.construct.BehaviorRegistry;
import me.antir.abilityframework.builtin.ability3.component.construct.ConstructMakeup;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import org.joml.Vector3d;
import java.util.ArrayList;

/**
 * The behavior that makes a construct a projectile (design doc 8.10): flight + collision
 * config, declared in a construct's {@code Behaviors} array —
 * <pre>{ "Type": "Projectile", "Speed": 14, "HitRadius": 0.7, "EntityHit": "Stop" }</pre>
 *
 * <p>It carries no per-tick work here ({@link #tick} is a no-op). The behavior instance IS the
 * projectile: its per-spawn clone holds the flight state (velocity, struck set, launch plan), and
 * {@link #onAttach} arms that state in place ({@link #initFlight}) alongside the engine
 * {@code Projectile} marker and the lifetime expiry — so EVERY spawn path gets a projectile by doing
 * nothing more than spawning the construct and leaving a {@link LaunchIntent} on the holder. The
 * dedicated, parallel-capable {@code AbilityProjectileSystem} (keyed on this behavior's own component
 * type) then owns kinematics + swept collision. Hit reactions
 * (OnHitEntity/OnHitBlock) and expiry (OnExpire/lifetime) are the construct's, not the behavior's —
 * a projectile is just a construct that flies.
 */
public class ProjectileBehavior implements ConstructBehavior
{
    /** What striking an entity does to the projectile. */
    public enum EntityHit
    {
        /** OnHitEntity runs once on the first entity struck and the projectile despawns. */
        Despawn,
        /** The projectile passes through, striking each entity it crosses exactly once. */
        Pierce,
        /** The projectile strikes the first entity once and HALTS there (velocity zeroed), still ticking until lifetime expires. */
        Stop;

        public static final EnumCodec<EntityHit> CODEC = new EnumCodec<>(EntityHit.class);
    }

    /** What a solid block in the flight path does to the projectile. */
    public enum BlockHit
    {
        /** OnHitBlock runs once and the projectile despawns (a fireball bursting on a wall). */
        Despawn,
        /** The projectile halts at the face and keeps ticking until its actions clear the path or lifetime expires. */
        Stop,
        /**
         * Blocks are ignored entirely: the projectile flies straight through, never halting or despawning,
         * and solid blocks don't shadow its entity hits either (a dismantle slash cuts through a wall to the
         * entity behind it). OnHitBlock never fires. Terrain destruction, if any, comes from OnTick actions.
         * Only a defender-side {@code ProjectileReaction} (a shield) can stop such a projectile.
         */
        Ignore;

        public static final EnumCodec<BlockHit> CODEC = new EnumCodec<>(BlockHit.class);
    }

    public static final BuilderCodec<ProjectileBehavior> CODEC = BuilderCodec.builder(ProjectileBehavior.class, ProjectileBehavior::new)
        .append(new KeyedCodec<>("Speed", ScaledFloat.CODEC), (b, v) -> b.speed = v, b -> b.speed).add()
        .append(new KeyedCodec<>("Gravity", ScaledFloat.CODEC), (b, v) -> b.gravity = v, b -> b.gravity)
        .documentation("Blocks per second squared of downward acceleration.").add()
        .append(new KeyedCodec<>("Drag", ScaledFloat.CODEC), (b, v) -> b.drag = v, b -> b.drag)
        .documentation("Fraction of velocity lost per second.").add()
        .<Float>append(new KeyedCodec<>("HitRadius", Codec.FLOAT), (b, v) -> b.hitRadius = v != null ? v : 0.3f, b -> b.hitRadius).add()
        .append(new KeyedCodec<>("HitShape", ShapeValue.CODEC), (b, v) -> b.hitShape = v, b -> b.hitShape)
        .documentation("Oriented entity-hit volume (any Shape — e.g. {\"Type\":\"Box\",\"Size\":[9,1,3]}), oriented to "
            + "the flight the same way a Velocity-oriented DestroyBlocks shape is: local +X=right, +Y=up, +Z=forward, "
            + "rolled by the projectile's roll. When set it REPLACES the HitRadius sphere for entity strikes, so an "
            + "entity is hit only inside this thin slash/grid volume (along the block path, not out to a fat radius). "
            + "HitRadius still governs the block-collision ray padding.").add()
        .append(new KeyedCodec<>("EntityHit", EntityHit.CODEC), (b, v) -> b.entityHit = v, b -> b.entityHit)
        .documentation("Despawn (default): first entity hit runs OnHitEntity and removes the projectile. "
            + "Pierce: passes through, hitting each entity once. Stop: strikes the first and halts there, ticking until expiry.").add()
        .append(new KeyedCodec<>("BlockHit", BlockHit.CODEC), (b, v) -> b.blockHit = v, b -> b.blockHit)
        .documentation("Despawn (default): a block hit runs OnHitBlock and removes the projectile. Stop: halts at the face, "
            + "ticking until its own actions clear the path or lifetime expires. Ignore: flies through terrain untouched "
            + "(no stop/despawn, blocks don't shadow entity hits) — only a defender's ProjectileReaction can stop it.").add()
        .append(new KeyedCodec<>("HitFluids", Codec.BOOLEAN), (b, v) -> b.hitFluids = v != null && v, b -> b.hitFluids)
        .documentation("True = a fluid cell (water/lava/…) counts as a block hit: it registers through the SAME path as a "
            + "solid block (runs OnHitBlock, applies the BlockHit outcome). Default false, so fluids are transparent to "
            + "flight. Ignored when BlockHit is Ignore (that turns off all terrain collision).").add()
        .append(new KeyedCodec<>("HitFilter", ConstructFilter.CODEC), (b, v) -> b.hitFilter = v, b -> b.hitFilter).add()
        .append(new KeyedCodec<>("HitsOwner", Codec.BOOLEAN), (b, v) -> b.hitsOwner = v != null && v, b -> b.hitsOwner).add()
        .<Float>append(new KeyedCodec<>("ModelPitch", Codec.FLOAT), (b, v) -> b.modelPitch = v != null ? v : 0.0f, b -> b.modelPitch)
        .documentation("Degrees added to the model's velocity-derived pitch — a fixed nose tilt for a model authored off-axis.").add()
        .<Float>append(new KeyedCodec<>("ModelYaw", Codec.FLOAT), (b, v) -> b.modelYaw = v != null ? v : 0.0f, b -> b.modelYaw).add()
        .<Float>append(new KeyedCodec<>("ModelRoll", Codec.FLOAT), (b, v) -> b.modelRoll = v != null ? v : 0.0f, b -> b.modelRoll)
        .documentation("Degrees of roll around the flight axis added to the model (e.g. fish: 90 or -90 to stand them upright).").add()
        .build();

    public ScaledFloat speed = ScaledFloat.of(20.0f);
    public ScaledFloat gravity = ScaledFloat.of(0.0f);
    public ScaledFloat drag = ScaledFloat.of(0.0f);
    public float hitRadius = 0.3f;
    /** Optional oriented entity-hit volume (velocity+roll frame: +X right, +Y up, +Z forward); null = HitRadius sphere. */
    public ShapeValue hitShape;
    public EntityHit entityHit = EntityHit.Despawn;
    public BlockHit blockHit = BlockHit.Despawn;
    /** True = fluid cells register as block hits (same OnHitBlock path + BlockHit outcome). */
    public boolean hitFluids;
    public ConstructFilter hitFilter;
    public boolean hitsOwner;
    public float modelPitch;
    public float modelYaw;
    public float modelRoll;

    // ---- Per-spawn flight state (folded from the former AbilityProjectile companion) ----
    /** Self-reference so the folded runtime reads its flight config via flight.* (was the companion's back-ref). */
    public transient ProjectileBehavior flight = this;
    /** The construct this projectile IS: its action lists, model pool and lifetime. */
    public transient ConstructProgram program;
    public transient int level = 1;
    public final transient Vector3d velocity = new Vector3d();
    /** Entities already struck — each entity is hit exactly once per projectile. */
    public final transient ArrayList<Ref<EntityStore>> struck = new ArrayList<>(4);
    public transient int ticksUntilPulse;
    public transient boolean pulsePhased;
    public transient boolean runDefTick = true;
    public transient float rollDegrees;
    public transient Ref<EntityStore> stoppedByReaction;
    public transient boolean canHitOwner;
    public transient LaunchPlan launchPlan;

    @Override
    public void link(LinkContext ctx)
    {
        speed.resolve(ctx, "Speed");
        gravity.resolve(ctx, "Gravity");
        drag.resolve(ctx, "Drag");
        if (hitShape != null) hitShape.resolve(ctx, "HitShape");
    }

    @Override
    public Component<EntityStore> clone()
    {
        ProjectileBehavior c = new ProjectileBehavior();
        c.speed = speed;
        c.gravity = gravity;
        c.drag = drag;
        c.hitRadius = hitRadius;
        c.hitShape = hitShape;
        c.entityHit = entityHit;
        c.blockHit = blockHit;
        c.hitFluids = hitFluids;
        c.hitFilter = hitFilter;
        c.hitsOwner = hitsOwner;
        c.modelPitch = modelPitch;
        c.modelYaw = modelYaw;
        c.modelRoll = modelRoll;
        return c;
    }

    /** No-op: the dedicated AbilityProjectileSystem owns projectile motion + collision, not BehaviorSystem. */
    @Override
    public void tick(float dt, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> construct)
    {}

    /** This behavior owns lifetime (armed in {@link #onAttach}) — no generic sequencer scheduling. */
    @Override
    public boolean ownsLifecycle() {
        return true;
    }

    /**
     * Turns the freshly-built construct into a live projectile: the {@code AbilityProjectile}
     * companion the sweep system queries, the engine {@code Projectile} marker, and the construct's
     * lifetime as a pausable Sequencer expiry. The spawner's {@link LaunchIntent} supplies aim, roll
     * and any staggered launch plan; it is consumed here so it never survives into a tick.
     *
     * <p>A construct with no intent still becomes a projectile — at rest, until something gives it
     * velocity. That is how LaunchConstruct's dormant orb works.
     */
    @Override
    public void onAttach(Holder<EntityStore> holder, Store<EntityStore> store, Construct construct)
    {
        ConstructProgram program = construct.assetId.isEmpty() ? null : ConstructDefinitions.get(construct.assetId);
        if (program == null) return;
        if (this.program != null) return; // already flying

        LaunchIntent intent = holder.getComponent(LaunchIntent.getComponentType());
        int level = Math.max(1, Math.min(construct.casterLevelAtSpawn, program.maxLevel));
        initFlight(program, level, intent);
        holder.putComponent(Projectile.getComponentType(), Projectile.INSTANCE);

        // getComponent + putComponent rather than ensureAndGetComponent: the engine's ensure
        // double-adds when the component is already queued (see the Sequencer spawn path).
        Sequencer sequencer = holder.getComponent(Sequencer.getComponentType());
        if (sequencer == null)
        {
            sequencer = new Sequencer();
            holder.putComponent(Sequencer.getComponentType(), sequencer);
        }
        float lifetime = intent != null && intent.lifetimeSecondsOverride >= 0.0f
            ? intent.lifetimeSecondsOverride : program.lifetimeSeconds.get(level);
        int tps = store.getExternalData().getWorld().getTps();
        scheduleLifetime(sequencer, program, Math.round(lifetime * tps));

        if (intent != null) holder.tryRemoveComponent(LaunchIntent.getComponentType());
    }

    @SuppressWarnings("unchecked")
    public static ComponentType<EntityStore, ProjectileBehavior> componentType() {
        return (ComponentType<EntityStore, ProjectileBehavior>) BehaviorRegistry.typeOf(ProjectileBehavior.class);
    }

    /**
     * A projectile built from a config behavior + program: a fresh flight instance (config
     * cloned, runtime initialized). Used by LaunchConstruct to make an arbitrary construct fly.
     */
    public static ProjectileBehavior of(ConstructProgram program, ProjectileBehavior flight, int level, LaunchIntent intent)
    {
        ProjectileBehavior p = (ProjectileBehavior) flight.clone();
        p.initFlight(program, level, intent);
        return p;
    }

    /** Initializes this projectile's flight state (velocity or a pending launch plan) in place. */
    public void initFlight(ConstructProgram program, int level, LaunchIntent intent)
    {
        this.program = program;
        this.level = level;
        this.ticksUntilPulse = 1;
        if (intent != null)
        {
            this.rollDegrees = intent.rollDegrees;
            this.runDefTick = intent.runDefTick;
            if (intent.plan != null) this.launchPlan = intent.plan;
            else this.velocity.set(intent.direction).mul(speed.get(level) * intent.speedScale);
        }
    }

    public boolean hasStruck(Ref<EntityStore> entity)
    {
        for (int i = 0; i < struck.size(); i++)
        {
            if (AbilityContext.sameEntity(struck.get(i), entity)) return true;
        }
        return false;
    }

    /** Installs this projectile's lifetime as a pausable construct-lifetime expiry on its Sequencer. */
    public static void scheduleLifetime(Sequencer sequencer, ConstructProgram program, int lifeTicks)
    {
        if (program == null) return;
        ConstructMakeup.scheduleLifetimeExpiry(sequencer, program.program, program.onExpire, lifeTicks);
    }

    /** Pre-launch gather/stagger plan (folded from AbilityProjectile). */
    public static final class LaunchPlan
    {
        public int delayTicks;
        public int gatherTicks;
        public float gatherDistance = 3.0f;
        public float gatherSmoothing = 8.0f;
        public float jitter = 0.4f;
        public float aimDistance = 40.0f;
        public float speedScale = 1.0f;

        public LaunchPlan copy()
        {
            LaunchPlan c = new LaunchPlan();
            c.delayTicks = delayTicks;
            c.gatherTicks = gatherTicks;
            c.gatherDistance = gatherDistance;
            c.gatherSmoothing = gatherSmoothing;
            c.jitter = jitter;
            c.aimDistance = aimDistance;
            c.speedScale = speedScale;
            return c;
        }
    }
}
