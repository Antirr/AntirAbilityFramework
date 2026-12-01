package me.antir.abilityframework.builtin.ability3.core.action.spawn;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.projectile.component.Projectile;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.runtime.Suspension;
import me.antir.abilityframework.builtin.ability3.core.runner.SuspensionOps;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ProjectileBehavior;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.LaunchIntent;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.Sequencer;
import me.antir.abilityframework.builtin.ability3.data.asset.ConstructDefinitions;
import me.antir.abilityframework.builtin.ability3.core.program.ConstructProgram;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import org.joml.Vector3d;

import java.util.logging.Level;

/**
 * Turns an already-spawned target construct into a live projectile — Pull Orb's "launch the
 * orb at any time after it's spawned". The construct keeps every component it had (Reservoir,
 * AbilityData, its Sequencer OnTick heartbeat, control behaviors); this action supplies only the
 * <em>flight</em> — velocity + collision config — and a launch-specific lifetime.
 *
 * <p>The flight config is a {@code "Config"} object: a {@link ProjectileBehavior}, decoded with that
 * behavior's own codec, so there is exactly one place the flight schema is defined and the launch
 * form reaches every key of it (HitShape, HitFilter, HitsOwner, the Model* offsets). Giving it here
 * rather than on the construct means the launched orb and the floating orb are the SAME construct
 * (one definition, one source of truth for VFX/damage/AoE) — a construct carrying a Projectile
 * behavior of its own would fire the moment it spawned.
 *
 * <p>OnHitEntity/OnExpire come from that construct. Its per-tick pulse keeps running construct-side,
 * so the projectile's own tick is suppressed to avoid pulsing twice.
 *
 * <pre>{"Type": "LaunchConstruct", "Construct": "arcane_blue_orb",
 *  "Config": {"Speed": 26, "HitRadius": 1.0, "EntityHit": "Pierce", "BlockHit": "Stop"}}</pre>
 *
 * <p>Lifetime is the construct's (reservoir / spawn-time schedule); a launch never resets it. Pass an
 * explicit positive {@code LifetimeSeconds} only when you want a launch-specific despawn override.
 *
 * <p>Omit {@code Config} and point {@code Construct} at a template that carries a Projectile
 * behavior — its flight is read from there instead.
 *
 * <p>Recapture (StopProjectile) strips the projectile back off and the construct drops into its
 * dormant control behavior right where it was.
 */
public class LaunchConstructAction implements Action
{
    private final HytaleLogger logger = HytaleLogger.forEnclosingClass();

    public static final BuilderCodec<LaunchConstructAction> CODEC = BuilderCodec.builder(LaunchConstructAction.class, LaunchConstructAction::new)
        .append(new KeyedCodec<>("Construct", Codec.STRING, true), (a, v) -> a.constructId = v != null ? v : "", a -> a.constructId)
        .documentation("Construct whose OnHitEntity/OnExpire/OnTick/model the launched projectile flies with.").add()
        .append(new KeyedCodec<>("SpeedScale", ScaledFloat.CODEC), (a, v) -> a.speedScale = v, a -> a.speedScale).add()
        .append(new KeyedCodec<>("Config", ProjectileBehavior.CODEC), (a, v) -> a.config = v, a -> a.config)
        .documentation("The flight: a Projectile behavior (Speed, Gravity, Drag, HitRadius, HitShape, EntityHit, "
            + "BlockHit, HitFilter, ...). Omit to read flight from the construct's own Projectile behavior.").add()
        .append(new KeyedCodec<>("LifetimeSeconds", ScaledFloat.CODEC), (a, v) -> a.lifetimeSeconds = v, a -> a.lifetimeSeconds)
        .documentation("OPTIONAL launch-specific despawn: an explicit positive value schedules OnExpire+despawn at timeout. Omit/<=0 (default) to leave lifetime ENTIRELY to the construct (its reservoir / spawn-time schedule) — the launch won't shorten or reset it.").add()
        .build();

    private String constructId = "";
    private ScaledFloat speedScale = ScaledFloat.of(1.0f);
    private ProjectileBehavior config;
    private ScaledFloat lifetimeSeconds = ScaledFloat.of(-1f);

    public LaunchConstructAction() {}

    /** Code-authoring: {@code new LaunchConstructAction("arcane_blue_orb").config(flight).lifetimeSeconds(6f)}. */
    public LaunchConstructAction(String constructId) { this.constructId = constructId != null ? constructId : ""; }

    public LaunchConstructAction speedScale(float speedScale) { this.speedScale = ScaledFloat.of(speedScale); return this; }
    public LaunchConstructAction config(ProjectileBehavior config) { this.config = config; return this; }
    public LaunchConstructAction lifetimeSeconds(float lifetimeSeconds) { this.lifetimeSeconds = ScaledFloat.of(lifetimeSeconds); return this; }

    /** Code-authoring shorthand for the {@code Config} object's keys; the JSON form nests them instead. */
    public LaunchConstructAction speed(float speed) { flight().speed = ScaledFloat.of(speed); return this; }
    public LaunchConstructAction gravity(float gravity) { flight().gravity = ScaledFloat.of(gravity); return this; }
    public LaunchConstructAction drag(float drag) { flight().drag = ScaledFloat.of(drag); return this; }
    public LaunchConstructAction hitRadius(float hitRadius) { flight().hitRadius = hitRadius; return this; }
    public LaunchConstructAction pierce() { flight().entityHit = ProjectileBehavior.EntityHit.Pierce; return this; }
    public LaunchConstructAction stopOnBlocks() { flight().blockHit = ProjectileBehavior.BlockHit.Stop; return this; }

    private ProjectileBehavior flight()
    {
        if (config == null) config = new ProjectileBehavior();
        return config;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (constructId.isEmpty()) ctx.error("LaunchConstruct needs a \"Construct\"");
        speedScale.resolve(ctx, "SpeedScale");
        lifetimeSeconds.resolve(ctx, "LifetimeSeconds");
        if (config != null)
        {
            ctx.push("Config");
            config.link(ctx);
            ctx.pop();
        }
        // The id resolves lazily (its own store compiles independently).
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        ConstructProgram program = ConstructDefinitions.get(constructId);
        ProjectileBehavior flight = config != null ? config
            : (program != null ? program.behavior(ProjectileBehavior.class) : null);
        if (program == null || flight == null)
        {
            logger.at(Level.WARNING).log("unknown construct '%s' (or it has no flight config)", constructId);
            return;
        }
        HeadRotation head = ctx.commandBuffer.getComponent(ctx.caster, HeadRotation.getComponentType());
        if (head == null) return;
        Vector3d direction = new Vector3d(head.getDirection());
        if (direction.lengthSquared() < 1.0e-9) return;
        direction.normalize();

        for (int i = 0; i < ctx.targetCount; i++)
        {
            Ref<EntityStore> target = ctx.targets[i];
            if (target == null || !target.isValid()) continue;
            if (ctx.commandBuffer.getComponent(target, ProjectileBehavior.componentType()) != null) continue; // already flying
            Construct tag = ctx.commandBuffer.getComponent(target, Construct.getComponentType());
            int level = Math.min(tag != null ? tag.casterLevelAtSpawn : ctx.level, program.maxLevel);

            LaunchIntent intent = LaunchIntent.along(direction, speedScale.value(ctx), 0.0f);
            // The launched construct already runs its OnTick construct-side; don't double it.
            intent.runDefTick = false;
            ProjectileBehavior projectile = ProjectileBehavior.of(program, flight, level, intent);
            ctx.commandBuffer.addComponent(target, ProjectileBehavior.componentType(), projectile);
            ctx.commandBuffer.addComponent(target, Projectile.getComponentType(), Projectile.INSTANCE);

            Sequencer sequencer = ctx.ensureComponent(target, Sequencer.getComponentType());
            // Clear any TIMELINE freeze a prior recapture left.
            SuspensionOps.resume(ctx.commandBuffer, target, Suspension.TIMELINE, ctx.tick(), ctx.tps());
            // Lifetime is the CONSTRUCT's business (its reservoir / its own spawn-time schedule): a launch
            // must not shorten or reset it. Only an EXPLICIT positive LifetimeSeconds imposes a launch-
            // specific despawn; omitted (<=0, the default) leaves the construct's lifecycle untouched.
            float lifeConfigured = lifetimeSeconds.value(ctx);
            if (lifeConfigured > 0f)
            {
                int lifeTicks = ctx.secondsToTicks(lifeConfigured);
                if (lifeTicks > 0) ProjectileBehavior.scheduleLifetime(sequencer, program, lifeTicks);
            }
        }
    }
}
