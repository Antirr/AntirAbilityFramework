package me.antir.abilityframework.builtin.ability3.core.action.spawn;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.*;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.asset.type.model.config.ModelAsset;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.DespawnComponent;
import com.hypixel.hytale.server.core.modules.time.TimeResource;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.*;
import me.antir.abilityframework.builtin.ability3.component.runtime.Suspension;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.construct.ConstructMakeup;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.*;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.data.XorShiftRandom;
import me.antir.abilityframework.builtin.ability3.core.program.ConstructProgram;
import me.antir.abilityframework.builtin.ability3.data.asset.ConstructDefinitions;
import me.antir.abilityframework.builtin.ability3.core.registry.ConstructSpawnComposers;
import me.antir.abilityframework.builtin.ability3.core.spawn.Aims;
import me.antir.abilityframework.builtin.ability3.core.spawn.AimStrategy;
import me.antir.abilityframework.builtin.ability3.core.spawn.CapPolicies;
import me.antir.abilityframework.builtin.ability3.core.spawn.CapPolicy;
import me.antir.abilityframework.builtin.ability3.core.spawn.ConstructSpawner;
import me.antir.abilityframework.builtin.ability3.core.spawn.OwnerLostPolicies;
import me.antir.abilityframework.builtin.ability3.core.spawn.OwnerLostPolicy;
import me.antir.abilityframework.builtin.ability3.core.spawn.Placements;
import me.antir.abilityframework.builtin.ability3.core.spawn.PlacementStrategy;
import me.antir.abilityframework.builtin.ability3.core.spawn.SpawnGeometry;
import me.antir.abilityframework.builtin.ability3.core.spawn.SpawnStrategies;
import me.antir.abilityframework.builtin.ability3.component.resource.AbilityScheduler;
import me.antir.abilityframework.builtin.ability3.core.WheelTask;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.CodecResolvers.LinkedStrategy;
import org.joml.Vector3d;

import java.util.UUID;

/**
 * Spawns construct entities (design doc 8): anything with independent lifetime is an
 * entity carrying Construct provenance, tracked owner-side in SummonTracker with
 * group caps. Lifetime rides the engine's DespawnComponent/DespawnSystem. OnSpawn
 * actions run with the new constructs as the target buffer.
 */
public class SpawnConstructAction implements Action
{
    private final HytaleLogger logger = HytaleLogger.forEnclosingClass();

    /**
     * Construct-side OnTick: {"IntervalSeconds": 0.25, "Actions": [...]} — the
     * construct's own continuous output (destruction, pulls, auras), running until it
     * dies regardless of who is nearby (unlike Area.WhileInside, which only fires
     * while the area has occupants). The Actions suspension channel pauses it.
     */
    public static class TickDef
    {
        public static final BuilderCodec<TickDef> CODEC = BuilderCodec.builder(TickDef.class, TickDef::new)
            .append(new KeyedCodec<>("IntervalSeconds", ScaledFloat.CODEC), (t, v) -> t.intervalSeconds = v, t -> t.intervalSeconds).add()
            .append(new KeyedCodec<>("Actions", ActionList.CODEC), (t, v) -> t.actions = v, t -> t.actions).add()
            .build();

        ScaledFloat intervalSeconds = ScaledFloat.of(0.25f);
        ActionList actions = ActionList.EMPTY;
    }

    /**
     * Projectile-only staggered launch (Dagon's swarm): the Count projectiles all spawn at once,
     * spaced out, hovering. Each then darts in front of the caster and fires toward their aim, one
     * after another, MinSeconds-MaxSeconds apart. {@code {"MinSeconds": 0.2, "MaxSeconds": 1.0,
     * "GatherDistance": 3, "SpawnSpread": 2.5, "Jitter": 0.4, "AimDistance": 40, "GatherSeconds": 0.3}}.
     */
    public static class LaunchStaggerDef
    {
        public static final BuilderCodec<LaunchStaggerDef> CODEC = BuilderCodec.builder(LaunchStaggerDef.class, LaunchStaggerDef::new)
            .append(new KeyedCodec<>("MinSeconds", ScaledFloat.CODEC), (d, v) -> d.minSeconds = v, d -> d.minSeconds)
            .documentation("Shortest gap before the next projectile in the stream launches.").add()
            .append(new KeyedCodec<>("MaxSeconds", ScaledFloat.CODEC), (d, v) -> d.maxSeconds = v, d -> d.maxSeconds)
            .documentation("Longest gap before the next projectile launches (rolled per shot).").add()
            .append(new KeyedCodec<>("SpawnSpread", ScaledFloat.CODEC), (d, v) -> d.spawnSpread = v, d -> d.spawnSpread)
            .documentation("Radius the dormant projectiles are scattered over while they wait.").add()
            .append(new KeyedCodec<>("GatherDistance", ScaledFloat.CODEC), (d, v) -> d.gatherDistance = v, d -> d.gatherDistance)
            .documentation("How far in front of the caster a projectile gathers to before firing.").add()
            .append(new KeyedCodec<>("GatherSeconds", ScaledFloat.CODEC), (d, v) -> d.gatherSeconds = v, d -> d.gatherSeconds)
            .documentation("How long the dart-to-front glide takes right before a projectile launches.").add()
            .append(new KeyedCodec<>("Smoothing", ScaledFloat.CODEC), (d, v) -> d.smoothing = v, d -> d.smoothing)
            .documentation("Glide approach rate (higher snaps tighter); 0 = hard snap.").add()
            .append(new KeyedCodec<>("Jitter", ScaledFloat.CODEC), (d, v) -> d.jitter = v, d -> d.jitter)
            .documentation("Random x/y scatter (blocks) at the launch point so the shots aren't single-file.").add()
            .append(new KeyedCodec<>("AimDistance", ScaledFloat.CODEC), (d, v) -> d.aimDistance = v, d -> d.aimDistance)
            .documentation("Shots aim at caster-eye + look * this, so jittered shots still converge on the aim.").add()
            .append(new KeyedCodec<>("SpeedScale", ScaledFloat.CODEC), (d, v) -> d.speedScale = v, d -> d.speedScale)
            .documentation("Launch speed = the projectile's Speed times this.").add()
            .build();

        ScaledFloat minSeconds = ScaledFloat.of(0.2f);
        ScaledFloat maxSeconds = ScaledFloat.of(1.0f);
        ScaledFloat spawnSpread = ScaledFloat.of(2.5f);
        ScaledFloat gatherDistance = ScaledFloat.of(3.0f);
        ScaledFloat gatherSeconds = ScaledFloat.of(0.3f);
        ScaledFloat smoothing = ScaledFloat.of(8.0f);
        ScaledFloat jitter = ScaledFloat.of(0.4f);
        ScaledFloat aimDistance = ScaledFloat.of(40.0f);
        ScaledFloat speedScale = ScaledFloat.of(1.0f);
    }

    public static final BuilderCodec<SpawnConstructAction> CODEC;

    private String modelId;
    private boolean chargeScale;
    private ScaledFloat scale = ScaledFloat.of(1.0f);
    private ScaledFloat count = ScaledFloat.of(1.0f);
    private ScaledFloat lifetimeSeconds = ScaledFloat.of(30.0f);
    private String group = "";
    private ScaledFloat groupCap = ScaledFloat.of(0.0f);
    private CapPolicy capPolicy = CapPolicies.REPLACE_OLDEST;
    private PlacementStrategy placement = Placements.CASTER;
    private ScaledFloat range = ScaledFloat.of(8.0f);
    private ScaledFloat pierceBlocks = ScaledFloat.of(0.0f);
    private ScaledFloat ringRadius = ScaledFloat.of(1.5f);
    private ActionList onSpawn = ActionList.EMPTY;
    private TickDef onTick;
    private Reservoir reservoirPrototype;
    private boolean suspendable;
    private Area areaPrototype;
    private BlockStructure blockStructurePrototype;
    private String constructId;

    // ---- code-authoring fluent setters (subset; mirror the JSON keys) ----------
    public SpawnConstructAction construct(String constructId) { this.constructId = constructId; return this; }
    public SpawnConstructAction model(String modelId) { this.modelId = modelId; return this; }
    public SpawnConstructAction group(String group) { this.group = group != null ? group : ""; return this; }
    public SpawnConstructAction groupCap(ScaledFloat cap) { this.groupCap = cap; return this; }
    public SpawnConstructAction capPolicy(String name) { this.capPolicy = SpawnStrategies.CAP_POLICIES.get(name); return this; }
    public SpawnConstructAction placement(String name) { this.placement = SpawnStrategies.PLACEMENTS.get(name); return this; }
    public SpawnConstructAction range(float range) { this.range = ScaledFloat.of(range); return this; }
    public SpawnConstructAction pierceBlocks(ScaledFloat pierceBlocks) { this.pierceBlocks = pierceBlocks; return this; }
    public SpawnConstructAction count(ScaledFloat count) { this.count = count; return this; }
    public SpawnConstructAction lifetimeSeconds(ScaledFloat lifetimeSeconds) { this.lifetimeSeconds = lifetimeSeconds; return this; }
    private AimStrategy aim = Aims.CASTER_LOOK;
    private ScaledFloat spreadDegrees = ScaledFloat.of(0.0f);
    private ScaledFloat rollDegrees = ScaledFloat.of(0.0f);
    private ScaledFloat randomRollDegrees = ScaledFloat.of(0.0f);
    private boolean fixedRandomRoll;
    private LaunchStaggerDef launchStagger;
    private ConstructBehavior[] behaviors = new ConstructBehavior[0];
    private java.util.Map<String, Double> initialData = java.util.Map.of();
    private java.util.Map<String, ScaledFloat> captures = java.util.Map.of();
    private ScaledFloat leashRange = ScaledFloat.of(0.0f);
    private OwnerLostPolicy onOwnerDeath = OwnerLostPolicies.CONTINUE;
    private ScaledFloat onOwnerDeathDelay = ScaledFloat.of(0.0f);
    private OwnerLostPolicy onParentLost = OwnerLostPolicies.DESUMMON;
    private ActionList onHitBy = ActionList.EMPTY;

    @Override
    public void link(LinkContext ctx)
    {
        count.resolve(ctx, "Count");
        count.validateRange(ctx, "Count", 0.0f, AbilityContext.MAX_TARGETS);
        lifetimeSeconds.resolve(ctx, "LifetimeSeconds");
        lifetimeSeconds.validateRange(ctx, "LifetimeSeconds", 0.0f, Float.MAX_VALUE);
        pierceBlocks.resolve(ctx, "PierceBlocks");
        pierceBlocks.validateRange(ctx, "PierceBlocks", 0.0f, 64.0f);
        groupCap.resolve(ctx, "GroupCap");
        groupCap.validateRange(ctx, "GroupCap", 0.0f, Float.MAX_VALUE);
        scale.resolve(ctx, "Scale");
        range.resolve(ctx, "Range");
        ringRadius.resolve(ctx, "RingRadius");
        spreadDegrees.resolve(ctx, "SpreadDegrees");
        rollDegrees.resolve(ctx, "RollDegrees");
        randomRollDegrees.resolve(ctx, "RandomRollDegrees");
        leashRange.resolve(ctx, "LeashRange");
        onOwnerDeathDelay.resolve(ctx, "OnOwnerDeathDelay");
        if (launchStagger != null)
        {
            launchStagger.minSeconds.resolve(ctx, "LaunchStagger.MinSeconds");
            launchStagger.maxSeconds.resolve(ctx, "LaunchStagger.MaxSeconds");
            launchStagger.spawnSpread.resolve(ctx, "LaunchStagger.SpawnSpread");
            launchStagger.gatherDistance.resolve(ctx, "LaunchStagger.GatherDistance");
            launchStagger.gatherSeconds.resolve(ctx, "LaunchStagger.GatherSeconds");
            launchStagger.smoothing.resolve(ctx, "LaunchStagger.Smoothing");
            launchStagger.jitter.resolve(ctx, "LaunchStagger.Jitter");
            launchStagger.aimDistance.resolve(ctx, "LaunchStagger.AimDistance");
            launchStagger.speedScale.resolve(ctx, "LaunchStagger.SpeedScale");
        }
        for (java.util.Map.Entry<String, ScaledFloat> capture : captures.entrySet()) {
            capture.getValue().resolve(ctx, "Capture." + capture.getKey());
        }
        // Model resolution stays lazy (execute-time): model assets may load after abilities.
        onSpawn.link(ctx, "OnSpawn");
        if (onTick != null)
        {
            onTick.intervalSeconds.resolve(ctx, "OnTick.IntervalSeconds");
            onTick.intervalSeconds.validateRange(ctx, "OnTick.IntervalSeconds", 0.01f, 60.0f);
            onTick.actions.link(ctx, "OnTick.Actions");
        }
        if (reservoirPrototype != null)
        {
            ctx.push("Reservoir");
            reservoirPrototype.link(ctx);
            ctx.pop();
        }
        if (areaPrototype != null)
        {
            ctx.push("Area");
            areaPrototype.link(ctx);
            ctx.pop();
        }
        if (blockStructurePrototype != null)
        {
            ctx.push("BlockStructure");
            blockStructurePrototype.link(ctx);
            ctx.pop();
        }
        ctx.push("Behaviors");
        for (int i = 0; i < behaviors.length; i++)
        {
            ctx.push("[" + i + "]");
            behaviors[i].link(ctx);
            ctx.pop();
        }
        ctx.pop();
        onHitBy.link(ctx, "OnHitBy");
        // The projectile id resolves lazily (its own store compiles independently).
    }

    @Override
    public void compileChildren(ProgramBuilder builder)
    {
        onSpawn.compile(builder);
        onHitBy.compile(builder);
        if (onTick != null) onTick.actions.compile(builder);
        if (reservoirPrototype != null) reservoirPrototype.compileChildren(builder);
        if (areaPrototype != null) areaPrototype.compileChildren(builder);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        // Spawn a Construct asset. A Projectile behavior on it makes the spawn a projectile: this
        // action supplies the aim (as a LaunchIntent) and the behavior's own attach hook installs
        // the flight. Lifetime, model pool and the OnHit*/OnExpire/OnTick lists are the construct's.
        ConstructProgram constructProgram = null;
        ProjectileBehavior flight = null;
        if (constructId != null && !constructId.isEmpty())
        {
            constructProgram = ConstructDefinitions.get(constructId);
            if (constructProgram == null)
            {
                logger.at(java.util.logging.Level.WARNING).log("unknown construct '%s'", constructId);
                return;
            }
            flight = constructProgram.behavior(ProjectileBehavior.class);
        }

        SpawnGeometry geometry = new SpawnGeometry(range.value(ctx), Math.max(0, Math.round(ctx.scaled(pierceBlocks))), 0.0f);
        Vector3d aimDir = null;
        Vector3d base;
        if (flight != null)
        {
            base = launchPosition(ctx);
            if (base == null) return;
            aimDir = aim.direction(ctx, base);
            if (aimDir == null) return;
        }
        else
        {
            base = placement.position(ctx, geometry);
            if (base == null) return;
        }
        int spawnCount = Math.max(1, Math.round(ctx.scaled(count) * (chargeScale ? ctx.chargeFraction : 1.0f)));

        SummonTracker tracker = ctx.ensureComponent(ctx.caster, SummonTracker.getComponentType());
        int cap = Math.max(0, Math.round(ctx.scaled(groupCap)));
        if (cap > 0)
        {
            int alive = tracker.pruneAndCount(ctx.store, group);
            int overflow = alive + spawnCount - cap;
            if (overflow > 0)
            {
                spawnCount = capPolicy.resolveOverflow(ctx, tracker, group, spawnCount, overflow);
                if (spawnCount <= 0) return;
            }
        }

        UUIDComponent casterUuidComponent = ctx.commandBuffer.getComponent(ctx.caster, UUIDComponent.getComponentType());
        UUID casterUuid = casterUuidComponent != null ? casterUuidComponent.getUuid() : null;

        // Construct-run spawns (a barrier's waves, a construct's OnTick) record parentage:
        // the spawner lists its children and each child carries the on-parent-lost policy,
        // so a collapsing parent can take its spawn with it (ConstructCascadeSystem). The
        // caster/owner stays the ORIGINAL actor throughout the chain (attitude, leash and
        // group caps all key off them); the parent link is the spawning construct itself.
        UUID parentUuid = null;
        Construct parentConstruct = ctx.self != null
            ? ctx.commandBuffer.getComponent(ctx.self, Construct.getComponentType()) : null;
        if (parentConstruct != null)
        {
            UUIDComponent selfUuid = ctx.commandBuffer.getComponent(ctx.self, UUIDComponent.getComponentType());
            if (selfUuid != null) parentUuid = selfUuid.getUuid();
        }
        // An explicit Model on the spawner overrides the construct's own pool/scale.
        ModelAsset overrideModel = modelId != null ? ModelAsset.getAssetMap().getAsset(modelId) : null;
        float lifetime = ctx.scaled(lifetimeSeconds);

        // LIGHTWEIGHT SPAWN: everything the ASSET declares (behaviors, Area/Reservoir/
        // BlockStructure/Data/OnHitBy, lifetime, OnTick, and — through the Projectile behavior's
        // attach hook — flight) attaches in ConstructSystems.BuilderSystem when the holder enters the
        // store. This action supplies the base entity, per-cast extras (aim, stagger, captures,
        // parentage), and the legacy INLINE makeup for asset-less spawns — inline lists run against
        // THIS ability's program.
        boolean constructSourced = constructProgram != null;
        Area inlineArea = constructSourced ? null : areaPrototype;
        Reservoir inlineReservoir = constructSourced ? null : reservoirPrototype;
        BlockStructure inlineBlockStructure = constructSourced ? null : blockStructurePrototype;
        ActionList inlineOnHitBy = constructSourced ? ActionList.EMPTY : onHitBy;
        java.util.Map<String, Double> spawnData = constructSourced ? java.util.Map.of() : initialData;
        // Capture bindings: caster-context values (level scaling, charge, calculators) snapshot
        // into the construct's AbilityData at spawn — construct/projectile-side lists run in the
        // construct's context where none of that caster state exists (Data reads recover it).
        // Captured keys WIN over asset Data defaults (the system only fills absent keys).
        if (!captures.isEmpty())
        {
            java.util.Map<String, Double> merged = new java.util.LinkedHashMap<>(spawnData);
            for (java.util.Map.Entry<String, ScaledFloat> capture : captures.entrySet()) {
                merged.put(capture.getKey(), (double) ctx.scaled(capture.getValue())
                    * (chargeScale ? ctx.chargeFraction : 1.0f));
            }
            spawnData = merged;
        }

        // Per-cast behavior prototypes: the action's declared set plus whatever content composers
        // inject (ConstructSpawnComposers — e.g. ARCANE's homing-domain reward). The ASSET's own
        // behaviors attach in BuilderSystem, so they are never merged in here.
        ConstructBehavior[] extraBehaviors = ConstructSpawnComposers.compose(ctx, constructProgram, behaviors);

        ctx.clearTargets();
        double cumulativeLaunchDelay = 0.0;
        for (int i = 0; i < spawnCount; i++)
        {
            Vector3d position = new Vector3d(base);
            if (flight == null && spawnCount > 1)
            {
                double angle = Math.PI * 2.0 * i / spawnCount;
                double ringR = ringRadius.value(ctx);
                position.add(Math.cos(angle) * ringR, 0.0, Math.sin(angle) * ringR);
            }
            else if (launchStagger != null && spawnCount > 1)
            {
                // Scatter the hovering projectiles around the caster so they read as spaced out while they wait.
                double angle = Math.PI * 2.0 * i / spawnCount;
                double spawnSpread = launchStagger.spawnSpread.value(ctx);
                position.add(Math.cos(angle) * spawnSpread, (i % 2) * 0.5,
                        Math.sin(angle) * spawnSpread);
            }

            ConstructSpawner.Request request = new ConstructSpawner.Request();
            request.program = constructProgram;
            request.position.set(position);
            request.ownerUuid = casterUuid;
            request.abilityId = ctx.program.id;
            request.group = group;
            request.level = ctx.level;
            request.chargeFraction = ctx.chargeFraction;
            request.chargeLevel = ctx.chargeLevel;
            request.castId = ctx.castId;
            request.rngSeed = (int) ctx.rng.nextLong();
            request.leashRange = leashRange.value(ctx);
            request.ownerLostPolicy = SpawnStrategies.OWNER_LOST_POLICIES.nameOf(onOwnerDeath);
            request.ownerLostDelaySeconds = onOwnerDeathDelay.value(ctx);
            request.modelOverride = overrideModel;
            request.overrideScale = scale.value(ctx);
            request.modelRng = ctx.rng;
            request.extraBehaviors = extraBehaviors;
            request.data = spawnData;

            if (flight != null)
            {
                // Spread the shots across the horizontal fan, then roll the flight axis so a single
                // slash definition can cut horizontally, vertically or anywhere between.
                Vector3d dir = new Vector3d(aimDir);
                float spreadDeg = spreadDegrees.value(ctx);
                if (spawnCount > 1 && spreadDeg > 0.0f)
                    dir.rotateY(Math.toRadians(spreadDeg) * (i / (double) (spawnCount - 1) - 0.5));

                // FixedRandomRoll: hash the roll from (castId, spawn index) instead of the live cast
                // RNG, so a repeating OnTick re-running this spawn cuts the same angles every pulse.
                float randomRollDeg = randomRollDegrees.value(ctx);
                float roll = rollDegrees.value(ctx) + (randomRollDeg > 0.0f
                    ? (fixedRandomRoll ? XorShiftRandom.unitFloat(ctx.castId, i) : ctx.rng.nextFloat()) * randomRollDeg
                    : 0.0f);
                LaunchIntent intent = LaunchIntent.along(dir, 1.0f, roll);
                if (launchStagger != null)
                {
                    // Spawn hovering; the projectile system gathers it in front of the caster and fires
                    // it when its staggered countdown ends. Delays accumulate so they launch in a stream.
                    float minSecondsV = launchStagger.minSeconds.value(ctx);
                    float span = Math.max(0.0f, launchStagger.maxSeconds.value(ctx) - minSecondsV);
                    cumulativeLaunchDelay += minSecondsV + ctx.rng.nextFloat() * span;
                    ProjectileBehavior.LaunchPlan plan = new ProjectileBehavior.LaunchPlan();
                    plan.delayTicks = Math.max(1, ctx.secondsToTicks((float) cumulativeLaunchDelay));
                    plan.gatherTicks = Math.max(1, ctx.secondsToTicks(launchStagger.gatherSeconds.value(ctx)));
                    plan.gatherDistance = launchStagger.gatherDistance.value(ctx);
                    plan.gatherSmoothing = launchStagger.smoothing.value(ctx);
                    plan.jitter = launchStagger.jitter.value(ctx);
                    plan.aimDistance = launchStagger.aimDistance.value(ctx);
                    plan.speedScale = launchStagger.speedScale.value(ctx);
                    intent.plan = plan;
                }
                request.launch = intent;
            }

            if (parentUuid != null)
            {
                request.parentUuid = parentUuid;
                request.parentLostPolicy = SpawnStrategies.OWNER_LOST_POLICIES.nameOf(onParentLost);
            }

            // The asset-less inline makeup: Area/Reservoir/BlockStructure/OnHitBy and a lifetime that
            // an asset construct would get from BuilderSystem instead.
            final Vector3d spawnPosition = position;
            java.util.List<Sequencer> sequencerOut = new java.util.ArrayList<>(1);
            request.decorate = holder ->
            {
                Sequencer sequencer = null;
                if (suspendable)
                {
                    sequencer = new Sequencer();
                    holder.putComponent(Sequencer.getComponentType(), sequencer);
                    sequencerOut.add(sequencer);
                }
                if (!constructSourced && lifetime > 0.0f)
                {
                    if (sequencer != null)
                    {
                        // Pausable lifetime: a Timeline-channel sequencer op instead of the
                        // engine's wall-clock DespawnComponent.
                        sequencer.schedule(Suspension.TIMELINE, ctx.secondsToTicks(lifetime), (store, commandBuffer, construct)
                                -> commandBuffer.removeEntity(construct, RemoveReason.REMOVE));
                    }
                    else
                    {
                        TimeResource time = ctx.commandBuffer.getResource(TimeResource.getResourceType());
                        holder.addComponent(DespawnComponent.getComponentType(), DespawnComponent.despawnInSeconds(time, lifetime));
                    }
                }
                if (inlineReservoir != null) ConstructMakeup.attachReservoir(holder, inlineReservoir, ctx.program);
                if (inlineArea != null) ConstructMakeup.attachArea(holder, inlineArea, ctx.program, ctx.level, ctx.tick());
                if (inlineBlockStructure != null)
                    ConstructMakeup.attachBlockStructure(holder, inlineBlockStructure, ctx.world, ctx.caster,
                        spawnPosition.x, spawnPosition.y, spawnPosition.z);
                if (!inlineOnHitBy.isEmpty())
                    holder.putComponent(ConstructInteractions.getComponentType(), ConstructInteractions.of(ctx.program, inlineOnHitBy));
            };

            ConstructSpawner.Spawned spawned = ConstructSpawner.spawn(ctx.commandBuffer, request);
            if (parentUuid != null) parentConstruct.addChild(spawned.uuid());
            tracker.add(spawned.uuid(), group);
            ctx.addTarget(spawned.ref(), null);

            // Inline OnTick only — an asset construct's heartbeat is scheduled by BuilderSystem.
            if (!constructSourced && onTick != null && !onTick.actions.isEmpty())
                scheduleConstructTick(ctx, spawned.ref(), sequencerOut.isEmpty() ? null : sequencerOut.get(0),
                    ctx.program, onTick.actions, onTick.intervalSeconds);
        }

        // OnSpawn consumes the freshly spawned constructs as targets; construct-sourced lists run against
        // the construct's own compiled program (its actions index that program, not this ability's).
        if (ctx.targetCount > 0)
        {
            if (constructSourced)
            {
                AbilityProgram savedProgram = ctx.program;
                ctx.program = constructProgram.program;
                constructProgram.onSpawn.run(ctx);
                ctx.program = savedProgram;
            }
            else
            {
                onSpawn.run(ctx);
            }
        }
    }

    /**
     * The construct's own heartbeat: rides the Sequencer's Actions channel when
     * suspendable (Suspend ["Actions"] pauses it — blue_freeze), else the global wheel.
     */
    private void scheduleConstructTick(AbilityContext ctx, Ref<EntityStore> construct, Sequencer sequencer,
                                       AbilityProgram program, ActionList actions, ScaledFloat intervalSeconds)
    {
        int interval = Math.max(1, ctx.secondsToTicks(ctx.scaled(intervalSeconds)));
        if (sequencer != null)
        {
            sequencer.scheduleRepeating(Suspension.ACTIONS, interval, interval,
                (store, commandBuffer, self) -> ConstructActions
                    .run(store, commandBuffer, self, program, actions, null));
            return;
        }
        AbilityScheduler scheduler = ctx.store.getResource(AbilityScheduler.getResourceType());

        scheduler.scheduleIn(ctx.tick(), interval, new WheelTask()
        {
            @Override
            public void run(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, long now)
            {
                if (!construct.isValid()) return;
                ConstructActions.run(store, commandBuffer, construct, program, actions, null);
                scheduler.scheduleIn(now, interval, this);
            }
        });
    }

    /** Projectile launch point: ctx.self's eye (caster for casts, construct for impact spawns). */
    private Vector3d launchPosition(AbilityContext ctx) {
        return ConstructSpawner.launchPosition(ctx.commandBuffer, ctx.self);
    }

    static
    {
        CODEC = BuilderCodec.builder(SpawnConstructAction.class, SpawnConstructAction::new)
                .append(new KeyedCodec<>("Model", Codec.STRING), (a, v) -> a.modelId = v, a -> a.modelId)
                .documentation("Model asset id for the construct's visual; omit for an invisible anchor.").add()
                .append(new KeyedCodec<>("Scale", ScaledFloat.CODEC), (a, v) -> a.scale = v, a -> a.scale).add()
                .append(new KeyedCodec<>("Count", ScaledFloat.CODEC), (a, v) -> a.count = v, a -> a.count).add()
                .append(new KeyedCodec<>("ChargeScale", Codec.BOOLEAN), (a, v) -> a.chargeScale = v != null && v, a -> a.chargeScale)
                .documentation("Scale Count by the cast's charge fraction (held / Charge.MaxSeconds).").add()
                .append(new KeyedCodec<>("LifetimeSeconds", ScaledFloat.CODEC), (a, v) -> a.lifetimeSeconds = v, a -> a.lifetimeSeconds)
                .documentation("0 means no automatic despawn.").add()
                .append(new KeyedCodec<>("Group", Codec.STRING), (a, v) -> a.group = v, a -> a.group).add()
                .append(new KeyedCodec<>("GroupCap", ScaledFloat.CODEC), (a, v) -> a.groupCap = v, a -> a.groupCap)
                .documentation("Max living members of Group per owner; 0 = unlimited. Level-scalable "
                        + "(array/formula/@Param), so leveling can raise how many stay out at once.").add()
                .append(new KeyedCodec<>("CapPolicy", LinkedStrategy.codec(SpawnStrategies.CAP_POLICIES, "ReplaceOldest")), (a, v) -> a.capPolicy = v, a -> a.capPolicy)
                .documentation("Registered cap policy name (Fail, ReplaceOldest, ...); literal or \"@Name\" Param.").add()
                .append(new KeyedCodec<>("Placement", LinkedStrategy.codec(SpawnStrategies.PLACEMENTS, "Caster")), (a, v) -> a.placement = v, a -> a.placement)
                .documentation("Registered placement name (Caster, LookPoint, FirstTarget, ...); literal or \"@Name\" Param.").add()
                .append(new KeyedCodec<>("Range", ScaledFloat.CODEC), (a, v) -> a.range = v, a -> a.range)
                .documentation("Max distance for LookPoint placement.").add()
                .append(new KeyedCodec<>("PierceBlocks", ScaledFloat.CODEC), (a, v) -> a.pierceBlocks = v, a -> a.pierceBlocks)
                .documentation("LookPoint only: total solid blocks the look-ray may pass through before it is " + "stopped at the last open point in front of them; scales per level.").add()
                .append(new KeyedCodec<>("RingRadius", ScaledFloat.CODEC), (a, v) -> a.ringRadius = v, a -> a.ringRadius)
                .documentation("Spawn circle radius when Count > 1.").add()
                .append(new KeyedCodec<>("OnSpawn", ActionList.CODEC), (a, v) -> a.onSpawn = v, a -> a.onSpawn)
                .documentation("Runs with the spawned constructs as the target buffer.").add()
                .append(new KeyedCodec<>("OnTick", TickDef.CODEC), (a, v) -> a.onTick = v, a -> a.onTick)
                .documentation("Construct-side periodic actions, running until the construct dies regardless of who is " + "nearby (unlike Area.WhileInside). Paused by the Actions suspension channel (blue_freeze).").add()
                .append(new KeyedCodec<>("Reservoir", Reservoir.CODEC), (a, v) -> a.reservoirPrototype = v, a -> a.reservoirPrototype)
                .documentation("Depletable value carried by each spawned construct (design doc 8.1).").add()
                .append(new KeyedCodec<>("Suspendable", Codec.BOOLEAN), (a, v) -> a.suspendable = v, a -> a.suspendable)
                .documentation("Routes the lifetime through a pausable Sequencer so Suspension's Timeline channel can freeze it.").add()
                .append(new KeyedCodec<>("Area", Area.CODEC), (a, v) -> a.areaPrototype = v, a -> a.areaPrototype)
                .documentation("Occupancy tracking with OnEnter/OnLeave/WhileInside hooks (design doc 8.7).").add()
                .append(new KeyedCodec<>("BlockStructure", BlockStructure.CODEC), (a, v) -> a.blockStructurePrototype = v, a -> a.blockStructurePrototype)
                .documentation("Physical blocks placed at spawn and restored when the construct ends.").add()
                .append(new KeyedCodec<>("Construct", Codec.STRING), (a, v) -> a.constructId = v, a -> a.constructId)
                .documentation("Construct asset id (constructs/*.json) to spawn; its Projectile behavior, if any, makes it a "
                        + "projectile, and its model/lifetime/OnHit*/OnExpire/OnTick come from the asset. Per-cast spawn "
                        + "params (Count, Placement, Aim, LaunchStagger) stay on this action.").add()
                .append(new KeyedCodec<>("Aim", LinkedStrategy.codec(SpawnStrategies.AIMS, "CasterLook")), (a, v) -> a.aim = v, a -> a.aim)
                .documentation("Registered aim name (CasterLook, ToFirstTarget, ...); literal or \"@Name\" Param.").add()
                .append(new KeyedCodec<>("SpreadDegrees", ScaledFloat.CODEC), (a, v) -> a.spreadDegrees = v, a -> a.spreadDegrees)
                .documentation("Horizontal volley spread when Count > 1.").add()
                .append(new KeyedCodec<>("RollDegrees", ScaledFloat.CODEC), (a, v) -> a.rollDegrees = v, a -> a.rollDegrees)
                .documentation("Projectile roll around its flight axis; orients Velocity-oriented destruction/VFX, never the flight path.").add()
                .append(new KeyedCodec<>("RandomRollDegrees", ScaledFloat.CODEC), (a, v) -> a.randomRollDegrees = v, a -> a.randomRollDegrees)
                .documentation("Extra per-projectile random roll in [0, this) added to RollDegrees (seeded cast RNG).").add()
                .append(new KeyedCodec<>("FixedRandomRoll", Codec.BOOLEAN), (a, v) -> a.fixedRandomRoll = v != null && v, a -> a.fixedRandomRoll)
                .documentation("true = the random roll is derived from the cast + spawn index, so every pulse of a repeating "
                        + "OnTick rolls IDENTICALLY; false (default) = re-rolled fresh each run.").add()
                .append(new KeyedCodec<>("LaunchStagger", LaunchStaggerDef.CODEC), (a, v) -> a.launchStagger = v, a -> a.launchStagger)
                .documentation("Projectiles only: spawn the whole Count at once, spaced out and hovering, then launch them "
                        + "one-by-one toward the caster's aim with random gaps (Dagon's swarm).").add()
                .append(new KeyedCodec<>("Behaviors", new com.hypixel.hytale.codec.codecs.array.ArrayCodec<>(AbilityRegistries.BEHAVIORS, ConstructBehavior[]::new)), (a, v) -> a.behaviors = v, a -> a.behaviors)
                .documentation("Construct brains (Homing, Orbit, FreezeWhenSeen, ...); adds to any the projectile definition declares.").add()
                .append(new KeyedCodec<>("Data", new com.hypixel.hytale.codec.codecs.map.MapCodec<>(Codec.DOUBLE, java.util.LinkedHashMap::new)), (a, v) -> a.initialData = v, a -> a.initialData)
                .documentation("Initial AbilityData values on each spawned construct (design doc 8.2).").add()
                .append(new KeyedCodec<>("Capture", new com.hypixel.hytale.codec.codecs.map.MapCodec<>(ScaledFloat.CODEC, java.util.LinkedHashMap::new)), (a, v) -> a.captures = v, a -> a.captures)
                .documentation("Caster-context values evaluated at spawn and written into each construct's AbilityData "
                        + "(level scaling, calculators; times the charge fraction when ChargeScale is set) — construct-side "
                        + "lists read them back with Data, where caster state is otherwise out of reach.").add()
                .append(new KeyedCodec<>("LeashRange", ScaledFloat.CODEC), (a, v) -> a.leashRange = v, a -> a.leashRange)
                .documentation("Teleport back to the owner past this distance (slow staggered check); 0 = off.").add()
                .append(new KeyedCodec<>("OnOwnerDeath", LinkedStrategy.codec(SpawnStrategies.OWNER_LOST_POLICIES, OwnerLostPolicies.CONTINUE.policyName())), (a, v) -> a.onOwnerDeath = v, a -> a.onOwnerDeath)
                .documentation("Registered owner-lost policy name (Continue, Desummon, ...); also applies on logout/removal. "
                        + "Continue keeps the construct on its own lifetime and ignores the owner's death entirely.").add()
                .append(new KeyedCodec<>("OnOwnerDeathDelay", ScaledFloat.CODEC), (a, v) -> a.onOwnerDeathDelay = v, a -> a.onOwnerDeathDelay)
                .documentation("Desummon only: seconds the construct outlives its lost owner before it goes. 0 = leaves with them. "
                        + "Pausable (Timeline channel), so a suspended construct's grace period freezes with it.").add()
                .append(new KeyedCodec<>("OnParentLost", LinkedStrategy.codec(SpawnStrategies.OWNER_LOST_POLICIES, OwnerLostPolicies.DESUMMON.policyName())), (a, v) -> a.onParentLost = v, a -> a.onParentLost)
                .documentation("Construct-run spawns only: what this construct does when the construct that spawned it is removed "
                        + "(Desummon follows it out; Continue lives on — AttachToTarget flips a latched construct to Continue).").add()
                .append(new KeyedCodec<>("OnHitBy", ActionList.CODEC), (a, v) -> a.onHitBy = v, a -> a.onHitBy)
                .documentation("Runs on the construct when it takes damage, attacker seeded (design doc 8.5).").add()
                .build();
    }
}
