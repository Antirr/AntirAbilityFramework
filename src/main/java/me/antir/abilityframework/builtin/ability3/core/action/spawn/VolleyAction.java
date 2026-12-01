package me.antir.abilityframework.builtin.ability3.core.action.spawn;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.LaunchIntent;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ProjectileBehavior;
import me.antir.abilityframework.builtin.ability3.core.spawn.ConstructSpawner;
import me.antir.abilityframework.data.XorShiftRandom;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.core.program.ConstructProgram;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.asset.ConstructDefinitions;
import me.antir.abilityframework.builtin.ability3.component.resource.AbilityScheduler;
import org.joml.Vector3d;

import java.util.logging.Level;

/**
 * Fires a volley of projectiles around the caster's look. Every shot flies perfectly
 * straight along its assigned direction — there is NO wobble unless the author asks
 * for JitterDegrees — and carries a spawn-time roll so a single slash definition can
 * cut horizontally, vertically, or anywhere in between (DestroyBlocks Orient:
 * Velocity reads it).
 *
 * <pre>{"Type": "Volley",
 *  "Projectiles": ["arcane_dismantle_slash"],
 *  "Rows": 3, "Columns": 3, "SpreadDegrees": 14, "PitchDegrees": 10,
 *  "RandomRollDegrees": 180, "StaggerSeconds": 0.1}</pre>
 *
 * With StaggerSeconds the shots fire one by one; each delayed shot re-reads the
 * caster's CURRENT aim and applies its grid offset to it, so a swept barrage tracks
 * the crosshair. Jitter/roll randomness comes from the seeded cast RNG at plan time —
 * predictions replay identically.
 */
public class VolleyAction implements Action
{
    private final HytaleLogger logger = HytaleLogger.forEnclosingClass();
    public static final BuilderCodec<VolleyAction> CODEC;

    private String[] constructIds = new String[0];
    private ScaledFloat rows = ScaledFloat.of(1.0f);
    private ScaledFloat columns = ScaledFloat.of(1.0f);
    private ScaledFloat spreadDegrees = ScaledFloat.of(0.0f);
    private ScaledFloat pitchDegrees = ScaledFloat.of(0.0f);
    private ScaledFloat jitterDegrees = ScaledFloat.of(0.0f);
    private ScaledFloat rollDegrees = ScaledFloat.of(0.0f);
    private ScaledFloat randomRollDegrees = ScaledFloat.of(0.0f);
    private boolean fixedRandomRoll;
    private ScaledFloat staggerSeconds = ScaledFloat.of(0.0f);
    private String group = "";
    private ScaledFloat speedScale = ScaledFloat.of(1.0f);

    @Override
    public void link(LinkContext ctx)
    {
        if (constructIds.length == 0) ctx.error("Volley needs at least one entry in \"Constructs\"");
        rows.resolve(ctx, "Rows");
        columns.resolve(ctx, "Columns");
        spreadDegrees.resolve(ctx, "SpreadDegrees");
        pitchDegrees.resolve(ctx, "PitchDegrees");
        jitterDegrees.resolve(ctx, "JitterDegrees");
        rollDegrees.resolve(ctx, "RollDegrees");
        randomRollDegrees.resolve(ctx, "RandomRollDegrees");
        staggerSeconds.resolve(ctx, "StaggerSeconds");
        speedScale.resolve(ctx, "SpeedScale");
        // Construct ids resolve lazily (their own store compiles independently).
    }

    /** Everything a (possibly delayed) shot needs, captured at plan time. */
    private record ShotPlan(ConstructProgram def, double yawOffset, double pitchOffset, float roll, String group,
                            float speedScale, String abilityId, int casterLevel, long castId, long rngSeed,
                            float chargeFraction, int chargeLevel) {
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        Ref<EntityStore> caster = ctx.caster;
        Vector3d origin = ConstructSpawner.launchPosition(ctx.commandBuffer, caster);
        Vector3d aim = currentAim(ctx.commandBuffer, caster);
        if (origin == null || aim == null) return;

        int shotRows = Math.max(1, (int) Math.round(rows.value(ctx)));
        int shotColumns = Math.max(1, (int) Math.round(columns.value(ctx)));
        boolean singleRandom = shotRows == 1 && shotColumns == 1 && constructIds.length > 1;
        float staggerSecondsV = staggerSeconds.value(ctx);
        int staggerTicks = staggerSecondsV > 0.0f ? Math.max(1, ctx.secondsToTicks(staggerSecondsV)) : 0;
        AbilityScheduler scheduler = staggerTicks > 0 ? ctx.store.getResource(AbilityScheduler.getResourceType()) : null;

        float spreadDeg = spreadDegrees.value(ctx);
        float pitchDeg = pitchDegrees.value(ctx);
        float jitterDeg = jitterDegrees.value(ctx);
        float rollDeg = rollDegrees.value(ctx);
        float randomRollDeg = randomRollDegrees.value(ctx);
        float shotSpeedScale = speedScale.value(ctx);

        ctx.clearTargets();
        for (int row = 0; row < shotRows; row++)
        {
            for (int column = 0; column < shotColumns; column++)
            {
                int shot = row * shotColumns + column;
                String id = singleRandom ? constructIds[ctx.rng.nextInt(constructIds.length)]
                    : constructIds[shot % constructIds.length];
                ConstructProgram def = ConstructDefinitions.get(id);
                if (def == null || def.behavior(ProjectileBehavior.class) == null)
                {
                    logger.at(Level.WARNING).log("unknown construct '%s' (or it has no Projectile behavior)", id);
                    continue;
                }

                // All randomness is drawn at plan time from the seeded cast RNG, so
                // delayed shots replay deterministically.
                double yawOffset = (shotColumns > 1 ? Math.toRadians(spreadDeg) * (column / (double) (shotColumns - 1) - 0.5) : 0.0)
                    + (jitterDeg > 0.0f ? Math.toRadians(jitterDeg) * (ctx.rng.nextFloat() * 2.0 - 1.0) : 0.0);
                double pitchOffset = (shotRows > 1 ? Math.toRadians(pitchDeg) * (row / (double) (shotRows - 1) - 0.5) : 0.0)
                    + (jitterDeg > 0.0f ? Math.toRadians(jitterDeg) * (ctx.rng.nextFloat() * 2.0 - 1.0) : 0.0);
                // FixedRandomRoll: hash the roll from (castId, shot) instead of the live cast RNG,
                // so a repeating OnTick re-running this volley cuts the same angles every pulse.
                float roll = rollDeg + (randomRollDeg > 0.0f
                    ? (fixedRandomRoll ? XorShiftRandom.unitFloat(ctx.castId, shot) : ctx.rng.nextFloat()) * randomRollDeg
                    : 0.0f);

                ShotPlan plan = new ShotPlan(def, yawOffset, pitchOffset,
                    roll, group, shotSpeedScale, ctx.program.id, ctx.level, ctx.castId, ctx.rng.nextLong(),
                    ctx.chargeFraction, ctx.chargeLevel);

                int delay = staggerTicks * shot;
                if (delay <= 0 || scheduler == null)
                {
                    Ref<EntityStore> spawned = fire(ctx.commandBuffer, ctx.store, caster, plan, origin, aim);
                    ctx.addTarget(spawned, null);
                }
                else
                {
                    scheduler.scheduleIn(ctx.tick(), delay, (store, commandBuffer, now) ->
                    {
                        if (caster == null || !caster.isValid()) return;
                        Vector3d fireOrigin = ConstructSpawner.launchPosition(commandBuffer, caster);
                        Vector3d fireAim = currentAim(commandBuffer, caster);
                        if (fireOrigin != null && fireAim != null)
                            fire(commandBuffer, store, caster, plan, fireOrigin, fireAim);
                    });
                }
            }
        }
    }

    /**
     * Spawns one shot: the plan's grid offset applied to the given aim, flying dead straight. The
     * construct's own Projectile behavior turns it into a projectile once the holder enters the
     * store, so this only has to say where it starts and where it points.
     */
    private static Ref<EntityStore> fire(CommandBuffer<EntityStore> commands, Store<EntityStore> store,
                                         Ref<EntityStore> caster, ShotPlan plan, Vector3d origin, Vector3d aim)
    {
        double yaw = Math.atan2(aim.x, aim.z) + plan.yawOffset;
        double pitch = Math.asin(Math.clamp(aim.y, -1.0, 1.0)) + plan.pitchOffset;
        pitch = Math.clamp(pitch, -1.55, 1.55);
        Vector3d direction = new Vector3d(Math.sin(yaw) * Math.cos(pitch), Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch));

        UUIDComponent casterUuid = commands.getComponent(caster, UUIDComponent.getComponentType());
        XorShiftRandom rng = new XorShiftRandom();
        rng.seed(plan.rngSeed);

        ConstructSpawner.Request request = new ConstructSpawner.Request();
        request.program = plan.def;
        request.position.set(origin);
        request.ownerUuid = casterUuid != null ? casterUuid.getUuid() : null;
        request.abilityId = plan.abilityId;
        request.group = plan.group;
        request.level = plan.casterLevel;
        request.chargeFraction = plan.chargeFraction;
        request.chargeLevel = plan.chargeLevel;
        request.castId = plan.castId;
        request.rngSeed = (int) plan.rngSeed;
        request.modelRng = rng;
        request.launch = LaunchIntent.along(direction, plan.speedScale, plan.roll);

        return ConstructSpawner.spawnTracked(store, commands, caster, request, plan.group).ref();
    }

    private static Vector3d currentAim(CommandBuffer<EntityStore> commands, Ref<EntityStore> caster)
    {
        HeadRotation head = commands.getComponent(caster, HeadRotation.getComponentType());
        if (head == null) return null;
        Vector3d aim = new Vector3d(head.getDirection());
        return aim.lengthSquared() < 1.0e-9 ? null : aim.normalize();
    }

    static
    {
        CODEC = BuilderCodec.builder(VolleyAction.class, VolleyAction::new)
                .append(new KeyedCodec<>("Constructs", Codec.STRING_ARRAY, true), (a, v) -> a.constructIds = v, a -> a.constructIds)
                .documentation("Projectile definition ids; shots alternate through the list.").add()
                .append(new KeyedCodec<>("Rows", ScaledFloat.CODEC), (a, v) -> a.rows = v, a -> a.rows).add()
                .append(new KeyedCodec<>("Columns", ScaledFloat.CODEC), (a, v) -> a.columns = v, a -> a.columns).add()
                .append(new KeyedCodec<>("SpreadDegrees", ScaledFloat.CODEC), (a, v) -> a.spreadDegrees = v, a -> a.spreadDegrees)
                .documentation("Total horizontal fan across the columns.").add()
                .append(new KeyedCodec<>("PitchDegrees", ScaledFloat.CODEC), (a, v) -> a.pitchDegrees = v, a -> a.pitchDegrees)
                .documentation("Total vertical fan across the rows.").add()
                .append(new KeyedCodec<>("JitterDegrees", ScaledFloat.CODEC), (a, v) -> a.jitterDegrees = v, a -> a.jitterDegrees)
                .documentation("OPTIONAL per-shot aim wobble; leave at 0 for perfectly straight shots.").add()
                .append(new KeyedCodec<>("RollDegrees", ScaledFloat.CODEC), (a, v) -> a.rollDegrees = v, a -> a.rollDegrees)
                .documentation("Base roll around each shot's flight axis (orients destruction/VFX, never flight).").add()
                .append(new KeyedCodec<>("RandomRollDegrees", ScaledFloat.CODEC), (a, v) -> a.randomRollDegrees = v, a -> a.randomRollDegrees)
                .documentation("Extra per-shot random roll in [0, this); 180 covers horizontal through vertical cuts.").add()
                .append(new KeyedCodec<>("FixedRandomRoll", Codec.BOOLEAN), (a, v) -> a.fixedRandomRoll = v != null && v, a -> a.fixedRandomRoll)
                .documentation("true = the random roll is derived from the cast + shot index, so every pulse of a repeating "
                    + "OnTick rolls IDENTICALLY; false (default) = re-rolled fresh each run.").add()
                .append(new KeyedCodec<>("StaggerSeconds", ScaledFloat.CODEC), (a, v) -> a.staggerSeconds = v, a -> a.staggerSeconds)
                .documentation("Delay between consecutive shots; staggered shots track the caster's current aim.").add()
                .append(new KeyedCodec<>("Group", Codec.STRING), (a, v) -> a.group = v, a -> a.group).add()
                .append(new KeyedCodec<>("SpeedScale", ScaledFloat.CODEC), (a, v) -> a.speedScale = v, a -> a.speedScale).add()
                .build();
    }
}
