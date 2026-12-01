package me.antir.abilityframework.builtin.ability3.core.action.spawn;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ConstructBehavior;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.HomingBehavior;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.LaunchIntent;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ProjectileBehavior;
import me.antir.abilityframework.builtin.ability3.core.spawn.ConstructSpawner;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.data.XorShiftRandom;
import me.antir.abilityframework.builtin.ability3.util.StatReads;
import me.antir.abilityframework.builtin.ability3.core.program.ConstructProgram;
import me.antir.abilityframework.builtin.ability3.data.asset.ConstructDefinitions;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.component.resource.AbilityScheduler;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Fires {@code Count} homing projectiles distributed across the gathered target buffer
 * ({@code ctx.targets}). The split is proportional to a per-target weight — a stat
 * ({@code WeightStat}) or a AbilityData key ({@code WeightData}) read off each target;
 * with neither, the shots split equally. Targets weighting ≤ 0 are spared. Shots stagger
 * out of one origin, each locked onto its assigned target.
 *
 * <p>This is the generic engine behind Dagon's death swarm (design doc §11): a small ARCANE
 * step gathers the domain's occupants into the buffer, writes each one's allocated share
 * as the weight, and sets {@link AbilityContext#originOverride} to the domain center;
 * this action does the rest.
 *
 * <pre>{"Type": "WeightedVolley", "Projectile": "arcane_dagon_shikigami", "Count": 24,
 *  "WeightData": "swarm_weight", "From": "Self", "OriginHeight": 2.0,
 *  "StaggerTicks": 2, "TurnRateDegrees": 200}</pre>
 */
public class WeightedVolleyAction implements Action
{
    public enum From
    {
        Caster,
        Self;

        public static final EnumCodec<From> CODEC = new EnumCodec<>(From.class);
    }

    private final HytaleLogger logger = HytaleLogger.forEnclosingClass();

    public static final BuilderCodec<WeightedVolleyAction> CODEC = BuilderCodec.builder(WeightedVolleyAction.class, WeightedVolleyAction::new)
        .append(new KeyedCodec<>("Construct", Codec.STRING, true), (a, v) -> a.constructId = v != null ? v : "", a -> a.constructId)
        .documentation("Construct id with a Projectile behavior.").add()
        .append(new KeyedCodec<>("Count", ScaledFloat.CODEC), (a, v) -> a.count = v, a -> a.count).add()
        .append(new KeyedCodec<>("WeightStat", Codec.STRING), (a, v) -> a.weightStatId = v, a -> a.weightStatId)
        .documentation("Per-target weight from this stat; omit for equal split.").add()
        .append(new KeyedCodec<>("WeightData", Codec.STRING), (a, v) -> a.weightData = v, a -> a.weightData)
        .documentation("Per-target weight from this AbilityData key; omit for equal split.").add()
        .append(new KeyedCodec<>("WeightMarker", Codec.BOOLEAN), (a, v) -> a.weightMarker = v != null && v, a -> a.weightMarker)
        .documentation("Per-target weight from the target's SureHitMarker percentage (domain waves).").add()
        .append(new KeyedCodec<>("From", From.CODEC), (a, v) -> a.from = v, a -> a.from)
        .documentation("Origin reference for the spawn point. Default Self (honors originOverride).").add()
        .append(new KeyedCodec<>("OriginHeight", ScaledFloat.CODEC), (a, v) -> a.originHeight = v, a -> a.originHeight)
        .documentation("Vertical offset added to the origin.").add()
        .append(new KeyedCodec<>("SpreadRadius", ScaledFloat.CODEC), (a, v) -> a.spreadRadius = v, a -> a.spreadRadius)
        .documentation("Radius the spawn points fan out over so the swarm doesn't stack on one block.").add()
        .append(new KeyedCodec<>("StaggerTicks", ScaledFloat.CODEC), (a, v) -> a.staggerTicks = v, a -> a.staggerTicks).add()
        .append(new KeyedCodec<>("TurnRateDegrees", ScaledFloat.CODEC), (a, v) -> a.turnRateDegrees = v, a -> a.turnRateDegrees).add()
        .append(new KeyedCodec<>("Group", Codec.STRING), (a, v) -> a.group = v, a -> a.group).add()
        .append(new KeyedCodec<>("SpeedScale", ScaledFloat.CODEC), (a, v) -> a.speedScale = v, a -> a.speedScale).add()
        .build();

    /**
     * Seam for the {@code WeightMarker} weight mode: resolves a per-target share weight from a
     * content-plugin mark (e.g. a domain's sure-hit designation carrying each occupant's shot
     * share). The framework stays agnostic of the concrete mark; a content plugin installs its
     * resolver at setup via {@link #setMarkerWeightProvider}. Default returns 0 (unmarked = spared).
     */
    @FunctionalInterface
    public interface MarkerWeightProvider
    {
        double weightOf(CommandBuffer<EntityStore> commands, Ref<EntityStore> target);
    }

    private static MarkerWeightProvider markerWeightProvider = (commands, target) -> 0.0;

    /** Installs the {@code WeightMarker}-mode weight source (content-plugin sure-hit share, etc.). */
    public static void setMarkerWeightProvider(MarkerWeightProvider provider)
    {
        if (provider != null) markerWeightProvider = provider;
    }

    private String constructId = "";
    private ScaledFloat count = ScaledFloat.of(24.0f);
    private String weightStatId;
    private int weightStat = Integer.MIN_VALUE;
    private String weightData;
    private int weightDataIndex = -1;
    private boolean weightMarker;
    private From from = From.Self;
    private ScaledFloat originHeight = ScaledFloat.of(0.0f);
    private ScaledFloat spreadRadius = ScaledFloat.of(1.5f);
    private ScaledFloat staggerTicks = ScaledFloat.of(2.0f);
    private ScaledFloat turnRateDegrees = ScaledFloat.of(200.0f);
    private String group = "";
    private ScaledFloat speedScale = ScaledFloat.of(1.0f);

    @Override
    public void link(LinkContext ctx)
    {
        count.resolve(ctx, "Count");
        count.validateRange(ctx, "Count", 1.0f, 128.0f);
        originHeight.resolve(ctx, "OriginHeight");
        spreadRadius.resolve(ctx, "SpreadRadius");
        staggerTicks.resolve(ctx, "StaggerTicks");
        turnRateDegrees.resolve(ctx, "TurnRateDegrees");
        speedScale.resolve(ctx, "SpeedScale");
        if (weightStatId != null) weightStat = ctx.assetIndex(EntityStatType.getAssetMap(), "entity stat", "WeightStat", weightStatId);
        if (weightData != null && !weightData.isEmpty()) weightDataIndex = DataKeys.intern(weightData);
        if (constructId.isEmpty())
            ctx.error("WeightedVolley needs a Construct id");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        ConstructProgram def = ConstructDefinitions.get(constructId);
        if (def == null || def.behavior(ProjectileBehavior.class) == null)
        {
            logger.at(Level.WARNING).log("unknown construct '%s' (or it has no Projectile behavior)", constructId);
            return;
        }

        Ref<EntityStore> reference = from == From.Caster ? ctx.caster : ctx.self;
        Vector3d origin;
        if (from == From.Self && ctx.originOverride != null)
        {
            origin = new Vector3d(ctx.originOverride);
        }
        else
        {
            TransformComponent transform = ctx.commandBuffer.getComponent(reference, TransformComponent.getComponentType());
            if (transform == null) return;
            origin = new Vector3d(transform.getPosition());
        }
        origin.add(0.0, ctx.scaled(originHeight), 0.0);

        // Allocate Count shots across the buffer by weight (equal split when no weights).
        ArrayList<Ref<EntityStore>> candidates = new ArrayList<>();
        ArrayList<Double> weights = new ArrayList<>();
        double sumWeight = 0.0;
        for (int i = 0; i < ctx.targetCount; i++)
        {
            Ref<EntityStore> target = ctx.targets[i];
            if (target == null || !target.isValid()) continue;
            double weight = weightOf(ctx, target);
            if (weight <= 0.0) continue;
            candidates.add(target);
            weights.add(weight);
            sumWeight += weight;
        }
        if (candidates.isEmpty()) return;

        int total = Math.max(1, Math.min(128, Math.round(ctx.scaled(count))));
        ArrayList<Ref<EntityStore>> shots = new ArrayList<>();
        for (int i = 0; i < candidates.size(); i++)
        {
            int n = (int) Math.round(total * weights.get(i) / sumWeight);
            for (int s = 0; s < n; s++) shots.add(candidates.get(i));
        }
        if (shots.isEmpty()) return;

        // Plain captures: the cast context dies with this cast, each staggered task re-reads them.
        AbilityScheduler scheduler = ctx.store.getResource(AbilityScheduler.getResourceType());
        int level = ctx.level;
        UUIDComponent casterUuid = ctx.commandBuffer.getComponent(ctx.caster, UUIDComponent.getComponentType());
        UUID owner = casterUuid != null ? casterUuid.getUuid() : null;
        Ref<EntityStore> caster = ctx.caster;
        String abilityId = ctx.program.id;
        long castId = ctx.castId;
        float turnRate = turnRateDegrees.value(ctx);
        String shotGroup = group;
        float radius = spreadRadius.value(ctx);
        float shotSpeedScale = speedScale.value(ctx);
        int stagger = (int) Math.round(staggerTicks.value(ctx));
        long now = ctx.tick();
        for (int i = 0; i < shots.size(); i++)
        {
            Ref<EntityStore> prey = shots.get(i);
            int delay = stagger > 0 ? stagger * i : 0;
            int index = i;
            if (delay == 0)
            {
                spawnOne(ctx.store, ctx.commandBuffer, def, origin, prey, caster, owner, abilityId, castId, level,
                    turnRate, shotGroup, radius, shotSpeedScale, index);
            }
            else
            {
                scheduler.scheduleIn(now, delay, (store, commandBuffer, fireTick) ->
                {
                    if (prey != null && prey.isValid())
                        spawnOne(store, commandBuffer, def, origin, prey, caster, owner, abilityId, castId, level,
                            turnRate, shotGroup, radius, shotSpeedScale, index);
                });
            }
        }
    }

    private double weightOf(AbilityContext ctx, Ref<EntityStore> target)
    {
        if (weightStat != Integer.MIN_VALUE) return StatReads.value(ctx.commandBuffer, target, weightStat, 0.0f);
        if (weightData != null && !weightData.isEmpty())
        {
            AbilityData data = ctx.commandBuffer.getComponent(target, AbilityData.getComponentType());
            return data != null ? data.getNumber(weightDataIndex, 0.0) : 0.0;
        }
        if (weightMarker)
        {
            return markerWeightProvider.weightOf(ctx.commandBuffer, target);
        }
        return 1.0;
    }

    private static void spawnOne(Store<EntityStore> store, CommandBuffer<EntityStore> commands, ConstructProgram def, Vector3d origin,
                                 Ref<EntityStore> prey, Ref<EntityStore> caster, UUID owner, String abilityId, long castId, int level,
                                 float turnRate, String group, float spreadRadius, float speedScale, int index)
    {
        TransformComponent preyTransform = commands.getComponent(prey, TransformComponent.getComponentType());
        if (preyTransform == null) return;

        // Fan the spawn points so the swarm doesn't stack on one block (golden-angle ring).
        Vector3d position = new Vector3d(origin).add(
            Math.cos(index * 2.399963) * spreadRadius, (index % 3) * 0.4, Math.sin(index * 2.399963) * spreadRadius);

        Vector3d direction = new Vector3d(preyTransform.getPosition()).add(0.0, 0.9, 0.0).sub(position);
        if (direction.lengthSquared() < 1.0e-6) direction.set(0.0, 1.0, 0.0);
        direction.normalize();

        // Each shot resolves its own model + scale from the construct's pool (Dagon's varied fish),
        // seeded by the shot index so the volley is deterministic yet diverse.
        XorShiftRandom rng = new XorShiftRandom();
        rng.seed(index * 7919L + 13L);

        ConstructSpawner.Request request = new ConstructSpawner.Request();
        request.program = def;
        request.position.set(position);
        request.ownerUuid = owner;
        request.abilityId = abilityId;
        request.group = group;
        request.level = level;
        request.castId = castId;
        request.rngSeed = index * 7919 + 13;
        request.modelRng = rng;
        request.launch = LaunchIntent.along(direction, speedScale, 0.0f);
        // Each shot is pre-assigned its prey, so it never re-acquires someone else's target.
        request.extraBehaviors = new ConstructBehavior[] {HomingBehavior.lockedOn(prey, turnRate, 96.0f)};

        ConstructSpawner.spawnTracked(store, commands, caster, request, group);
    }
}
