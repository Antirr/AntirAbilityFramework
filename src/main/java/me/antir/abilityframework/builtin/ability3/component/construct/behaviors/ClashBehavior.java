package me.antir.abilityframework.builtin.ability3.component.construct.behaviors;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageCause;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.component.construct.BehaviorRegistry;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ConstructProgram;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import org.joml.Vector3d;

/**
 * Opt-in projectile-vs-projectile beam clash: two flying projectiles that BOTH carry this behavior
 * and belong to different owners lock together when they meet — flight, OnTick pulses, lifetime and
 * steer behaviors all suspend, the pair jitters in place around a frozen anchor, and their powers
 * are compared. A side at least {@code PushThreshold} stronger pushes the pair along its own flight
 * direction (faster the bigger the gap, no rotation); at {@code DominateRatio} or above the weaker
 * projectile is despawned outright. Near-equal powers run out the {@code StalemateSeconds} timer and
 * detonate both in a sphere of AoE damage. Driven by {@code ProjectileClashSystem}; declared in a
 * construct's {@code Behaviors} array beside its Projectile —
 * <pre>{ "Type": "Clash", "DetectRadius": 1.2, "PowerKey": "Power", "DominateRatio": 2.5 }</pre>
 *
 * <p>Power is read from the construct's {@code AbilityData} number under {@code PowerKey} (seed it
 * via the asset's {@code Data} map or SpawnConstruct's {@code Capture}), falling back to the authored
 * {@code Power} scale when the key is absent.
 *
 * <p>Transition VFX/sound/extras are AUTHORED ACTIONS: the {@code OnStart}/{@code OnWin}/{@code OnLose}/
 * {@code OnStalemate} lists run on the construct at each transition with the opponent seeded as the
 * target and {@code ClashPower}/{@code ClashOpponentPower}/{@code ClashRatio} (plus {@code ClashDamage}/
 * {@code ClashRadius} on stalemate) already published to its {@code AbilityData}. Only the comparison,
 * freeze/push physics and the stalemate's sphere of AoE damage are built in. Each transition also fires
 * the matching signal ({@code ClashStart}/{@code ClashWin}/{@code ClashLose}/{@code ClashStalemate}) for
 * book-side OnSignal triggers.
 */
public class ClashBehavior implements ConstructBehavior
{
    /** How the stalemate explosion's damage is derived from the two clashing powers. */
    public enum ExplodeMode
    {
        /** The higher of the two powers, times {@code ExplodeScale}. */
        Highest,
        /** Both powers summed, times {@code ExplodeScale} (authors usually want ExplodeScale 1.0 here). */
        Sum;

        public static final EnumCodec<ExplodeMode> CODEC = new EnumCodec<>(ExplodeMode.class);
    }

    public static final BuilderCodec<ClashBehavior> CODEC = BuilderCodec.builder(ClashBehavior.class, ClashBehavior::new)
        .<Float>append(new KeyedCodec<>("DetectRadius", Codec.FLOAT), (b, v) -> b.detectRadius = v != null ? v : 1.0f, b -> b.detectRadius)
        .documentation("This projectile's clash reach (blocks). Two clash projectiles lock when their centers come "
            + "within the SUM of their DetectRadius values. Fast projectiles can tunnel past each other in one tick — "
            + "size this generously relative to per-tick travel.").add()
        .append(new KeyedCodec<>("PowerKey", Codec.STRING), (b, v) -> b.powerKey = v, b -> b.powerKey)
        .documentation("AbilityData number holding this projectile's clash power/damage (default \"Power\"). Seed it "
            + "with the construct's / SpawnConstruct's Data map or a cast-time CaptureValue; absent = the Power field below.").add()
        .append(new KeyedCodec<>("Power", ScaledFloat.CODEC), (b, v) -> b.power = v, b -> b.power)
        .documentation("Fallback clash power when the PowerKey number is absent; scales per level.").add()
        .<Float>append(new KeyedCodec<>("PushThreshold", Codec.FLOAT), (b, v) -> b.pushThreshold = v != null ? v : 0.10f, b -> b.pushThreshold)
        .documentation("Fractional advantage that starts pushing (0.10 = 10% stronger). Below it the clash is a stalemate.").add()
        .append(new KeyedCodec<>("DominateRatio", ScaledFloat.CODEC), (b, v) -> b.dominateRatio = v, b -> b.dominateRatio)
        .documentation("Power ratio at (or above) which the stronger projectile instantly despawns the weaker (default 2.5).").add()
        .append(new KeyedCodec<>("MaxPushSpeed", ScaledFloat.CODEC), (b, v) -> b.maxPushSpeed = v, b -> b.maxPushSpeed)
        .documentation("Blocks per second the locked pair moves at when the advantage reaches DominateRatio; the push "
            + "speed ramps linearly from 0 at PushThreshold up to this.").add()
        .append(new KeyedCodec<>("StalemateSeconds", ScaledFloat.CODEC), (b, v) -> b.stalemateSeconds = v, b -> b.stalemateSeconds)
        .documentation("Clash duration cap. On expiry a pushing clash resolves as a win for the stronger side; a "
            + "near-equal clash detonates both projectiles.").add()
        .append(new KeyedCodec<>("ExplodeMode", ExplodeMode.CODEC), (b, v) -> b.explodeMode = v, b -> b.explodeMode)
        .documentation("Stalemate explosion damage: Highest (default) = max(powerA, powerB) * ExplodeScale; "
            + "Sum = (powerA + powerB) * ExplodeScale.").add()
        .<Float>append(new KeyedCodec<>("ExplodeScale", Codec.FLOAT), (b, v) -> b.explodeScale = v != null ? v : 1.5f, b -> b.explodeScale)
        .documentation("Multiplier on the ExplodeMode amount (default 1.5).").add()
        .append(new KeyedCodec<>("ExplodeRadius", ScaledFloat.CODEC), (b, v) -> b.explodeRadius = v, b -> b.explodeRadius)
        .documentation("Base sphere radius (blocks) of the stalemate explosion.").add()
        .<Float>append(new KeyedCodec<>("RadiusPerPower", Codec.FLOAT), (b, v) -> b.radiusPerPower = v != null ? v : 0.0f, b -> b.radiusPerPower)
        .documentation("Blocks added to ExplodeRadius per point of explosion damage — bigger clashes blow bigger holes. "
            + "0 (default) = fixed radius. E.g. 0.03 with a 150 explosion = +4.5 blocks.").add()
        .append(new KeyedCodec<>("MaxExplodeRadius", ScaledFloat.CODEC), (b, v) -> b.maxExplodeRadius = v, b -> b.maxExplodeRadius)
        .documentation("Cap on the power-scaled explosion radius (default 12).").add()
        .<Float>append(new KeyedCodec<>("LoseExplodeScale", Codec.FLOAT), (b, v) -> b.loseExplodeScale = v != null ? v : 0.5f, b -> b.loseExplodeScale)
        .documentation("A losing/dominated projectile detonates on despawn: damage = its OWN power times this, in a "
            + "smaller sphere (base ExplodeRadius scaled by this, then RadiusPerPower growth, same cap). Default 0.5; "
            + "0 disables — the near-equal stalemate stays the big mutual blast (ExplodeMode x ExplodeScale).").add()
        .append(new KeyedCodec<>("ExplodeCause", Codec.STRING), (b, v) -> b.explodeCauseId = v, b -> b.explodeCauseId)
        .documentation("Damage cause asset id for the stalemate explosion (default Physical).").add()
        .append(new KeyedCodec<>("OnStart", ActionList.CODEC), (b, v) -> b.onStart = v, b -> b.onStart)
        .documentation("Runs on this construct when the pair locks (opponent seeded as the target; ClashPower/"
            + "ClashOpponentPower/ClashRatio already in AbilityData). VFX, sounds, camera shakes go here.").add()
        .append(new KeyedCodec<>("OnWin", ActionList.CODEC), (b, v) -> b.onWin = v, b -> b.onWin)
        .documentation("Runs on this construct when it wins the clash (dominate or push-out), before it resumes flight.").add()
        .append(new KeyedCodec<>("OnLose", ActionList.CODEC), (b, v) -> b.onLose = v, b -> b.onLose)
        .documentation("Runs on this construct when it loses the clash, just before it is despawned.").add()
        .append(new KeyedCodec<>("OnStalemate", ActionList.CODEC), (b, v) -> b.onStalemate = v, b -> b.onStalemate)
        .documentation("Runs on this construct when the countdown expires near-equal, just before both despawn — the "
            + "explosion's VFX/sound live here; ClashDamage/ClashRadius are in AbilityData. The built-in sphere of AoE "
            + "damage is dealt by the system either way (zero ExplodeScale to author your own).").add()
        .<Float>append(new KeyedCodec<>("Jitter", Codec.FLOAT), (b, v) -> b.jitter = v != null ? v : 0.12f, b -> b.jitter)
        .documentation("Blocks of random per-tick shake around the frozen anchor while clashing (the strain VFX). 0 = none.").add()
        .append(new KeyedCodec<>("ClashParticle", Codec.STRING), (b, v) -> b.clashParticle = v, b -> b.clashParticle)
        .documentation("Particle system re-emitted at the clash midpoint every ParticleSeconds while locked.").add()
        .<Float>append(new KeyedCodec<>("ParticleSeconds", Codec.FLOAT), (b, v) -> b.particleSeconds = v != null ? v : 0.2f, b -> b.particleSeconds)
        .documentation("Re-emit interval for ClashParticle.").add()
        .append(new KeyedCodec<>("Signals", Codec.BOOLEAN), (b, v) -> b.signals = v == null || v, b -> b.signals)
        .documentation("Fire ClashStart/ClashWin/ClashLose/ClashStalemate signals on both constructs (default true) — "
            + "hook them with a SignalListener behavior for bespoke reactions.").add()
        .append(new KeyedCodec<>("AllowSameOwner", Codec.BOOLEAN), (b, v) -> b.allowSameOwner = v != null && v, b -> b.allowSameOwner)
        .documentation("TESTING: let one caster's own projectiles clash with each other (different casts only — a "
            + "same-cast volley never self-clashes). Default false: only different owners clash.").add()
        .build();

    public float detectRadius = 1.0f;
    public String powerKey = "Power";
    public ScaledFloat power = ScaledFloat.of(1.0f);
    public float pushThreshold = 0.10f;
    public ScaledFloat dominateRatio = ScaledFloat.of(2.5f);
    public ScaledFloat maxPushSpeed = ScaledFloat.of(6.0f);
    public ScaledFloat stalemateSeconds = ScaledFloat.of(4.0f);
    public ExplodeMode explodeMode = ExplodeMode.Highest;
    public float explodeScale = 1.5f;
    public ScaledFloat explodeRadius = ScaledFloat.of(4.0f);
    public float radiusPerPower;
    public ScaledFloat maxExplodeRadius = ScaledFloat.of(12.0f);
    public float loseExplodeScale = 0.5f;
    public String explodeCauseId = "Physical";
    public float jitter = 0.12f;
    public String clashParticle;
    public float particleSeconds = 0.2f;
    public boolean signals = true;
    public boolean allowSameOwner;
    public ActionList onStart = ActionList.EMPTY;
    public ActionList onWin = ActionList.EMPTY;
    public ActionList onLose = ActionList.EMPTY;
    public ActionList onStalemate = ActionList.EMPTY;

    /** Interned {@link #powerKey} index (link time). */
    public transient int powerKeyIndex = -1;
    /** Resolved {@link #explodeCauseId} damage-cause index (link time). */
    public transient int explodeCause = Integer.MIN_VALUE;
    /** The compiled construct-carrier program the transition lists run against (captured at bake). */
    public transient AbilityProgram program;

    // ---- Per-spawn clash state (set by ProjectileClashSystem) ----
    /** The projectile this one is locked with; null = not clashing (scanning mode). */
    public transient Ref<EntityStore> partner;
    /** Frozen hold point; jitter offsets render around it, pushes advance it. */
    public final transient Vector3d anchor = new Vector3d();
    /** This side's flight direction at lock time — the axis it pushes the pair along when it is winning. */
    public final transient Vector3d pushDir = new Vector3d();
    /** This side's power, resolved once at lock time. */
    public transient double clashPower;
    /** Construct level at lock time (for the ScaledFloat reads during the clash). */
    public transient int clashLevel = 1;
    /** Stalemate countdown; only the pair's driver side decrements it. */
    public transient int ticksRemaining;
    /** Ticks until the next ClashParticle re-emit (driver side). */
    public transient int particleCooldown;

    @SuppressWarnings("unchecked")
    public static ComponentType<EntityStore, ClashBehavior> componentType() {
        return (ComponentType<EntityStore, ClashBehavior>) BehaviorRegistry.typeOf(ClashBehavior.class);
    }

    @Override
    public void link(LinkContext ctx)
    {
        power.resolve(ctx, "Power");
        dominateRatio.resolve(ctx, "DominateRatio");
        maxPushSpeed.resolve(ctx, "MaxPushSpeed");
        stalemateSeconds.resolve(ctx, "StalemateSeconds");
        explodeRadius.resolve(ctx, "ExplodeRadius");
        maxExplodeRadius.resolve(ctx, "MaxExplodeRadius");
        if (powerKey == null || powerKey.isBlank()) ctx.error("Clash PowerKey must not be blank");
        else powerKeyIndex = DataKeys.intern(powerKey);
        if (pushThreshold < 0.0f) ctx.error("Clash PushThreshold must be >= 0");
        explodeCause = ctx.assetIndex(DamageCause.getAssetMap(), "damage cause", "ExplodeCause", explodeCauseId);
        onStart.link(ctx, "OnStart");
        onWin.link(ctx, "OnWin");
        onLose.link(ctx, "OnLose");
        onStalemate.link(ctx, "OnStalemate");
    }

    @Override
    public void compileChildren(ProgramBuilder builder)
    {
        onStart.compile(builder);
        onWin.compile(builder);
        onLose.compile(builder);
        onStalemate.compile(builder);
    }

    @Override
    public void bake(ConstructProgram program)
    {
        this.program = program.program;
    }

    @Override
    public Component<EntityStore> clone()
    {
        ClashBehavior c = new ClashBehavior();
        c.detectRadius = detectRadius;
        c.powerKey = powerKey;
        c.power = power;
        c.pushThreshold = pushThreshold;
        c.dominateRatio = dominateRatio;
        c.maxPushSpeed = maxPushSpeed;
        c.stalemateSeconds = stalemateSeconds;
        c.explodeMode = explodeMode;
        c.explodeScale = explodeScale;
        c.explodeRadius = explodeRadius;
        c.radiusPerPower = radiusPerPower;
        c.maxExplodeRadius = maxExplodeRadius;
        c.loseExplodeScale = loseExplodeScale;
        c.explodeCauseId = explodeCauseId;
        c.jitter = jitter;
        c.clashParticle = clashParticle;
        c.particleSeconds = particleSeconds;
        c.signals = signals;
        c.allowSameOwner = allowSameOwner;
        c.onStart = onStart;
        c.onWin = onWin;
        c.onLose = onLose;
        c.onStalemate = onStalemate;
        c.powerKeyIndex = powerKeyIndex;
        c.explodeCause = explodeCause;
        c.program = program;
        return c;
    }
}
