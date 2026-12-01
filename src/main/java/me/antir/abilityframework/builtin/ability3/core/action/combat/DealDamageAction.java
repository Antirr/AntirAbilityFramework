package me.antir.abilityframework.builtin.ability3.core.action.combat;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.asset.type.particle.config.WorldParticle;
import com.hypixel.hytale.server.core.asset.type.soundevent.config.SoundEvent;
import com.hypixel.hytale.server.core.meta.MetaKey;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageCause;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.calc.CalculatorRef;
import me.antir.abilityframework.builtin.ability3.data.damage.AbilityDamage;
import me.antir.abilityframework.builtin.ability3.data.damage.DamageKnockback;
import me.antir.abilityframework.data.combat.DamageMetadataItems;
import me.antir.abilityframework.data.combat.IDamageMetadata;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.debug.AbilityDebug;
import com.hypixel.hytale.server.core.modules.debug.DebugUtils;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import org.joml.Vector3d;
import org.joml.Vector4d;

import java.util.Map;

/**
 * Deals damage to every gathered target through the engine damage pipeline
 * (gather/filter/apply systems, armor, death — design doc 6.2: we orchestrate
 * engine verbs, we do not reimplement them).
 */
public class DealDamageAction implements Action
{
    public static final BuilderCodec<DealDamageAction> CODEC;

    /** Marks trigger-originated damage so passive triggers never chain off each other. */
    public static final MetaKey<Boolean> TRIGGER_DAMAGE = Damage.META_REGISTRY.registerMetaObject(data -> Boolean.FALSE);

    private ScaledFloat base = ScaledFloat.of(1.0f);
    // Authored ids (JSON or code); interned to indexes in link.
    private String causeId = "Physical";
    private String impactSoundId;
    private int cause = Integer.MIN_VALUE;
    private boolean chargeScale;
    private CalculatorRef calculator;
    private WorldParticle[] impactParticles;
    private int impactSound = Integer.MIN_VALUE;
    private Map<String, IDamageMetadata> metadata;
    private boolean overrideItemMetadata;
    private DamageKnockback knockback;
    private transient Damage.Particles impactParticlesMeta;

    public DealDamageAction() {}

    public DealDamageAction(ScaledFloat base, String causeName)
    {
        this.base = base;
        this.causeId = causeName;
    }

    @Override
    public void link(LinkContext ctx)
    {
        base.resolve(ctx, "Base");
        base.validateRange(ctx, "Base", 0.0f, Float.MAX_VALUE);
        cause = ctx.assetIndex(DamageCause.getAssetMap(), "damage cause", "Cause", causeId);
        if (impactSoundId != null) impactSound = ctx.assetIndex(SoundEvent.getAssetMap(), "sound event", "ImpactSound", impactSoundId);
        if (calculator != null) calculator.resolve(ctx, "Calculator");
        if (knockback != null) knockback.link(ctx);
        impactParticlesMeta = impactParticles != null && impactParticles.length > 0
                ? new Damage.Particles(null, impactParticles, ParticleUtil.DEFAULT_PARTICLE_DISTANCE) : null;
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        float baseAmount = ctx.scaled(base);
        if (chargeScale) baseAmount *= ctx.chargeFraction;

        for (int i = 0; i < ctx.targetCount; i++)
        {
            // Per target: victim-dependent calculators (e.g. MissingStat on Target) differ per hit.
            float amount = calculator != null
                ? baseAmount * calculator.compute(ctx, ctx.targets[i])
                : baseAmount;
            if (amount <= 0.0f) continue;

            Damage damage = AbilityDamage.build(ctx, ctx.targets[i], cause, amount);
            if (metadata != null && !metadata.isEmpty())
            {
                // Copy each authored (shared-flyweight) descriptor, stamp it under its own typed
                // key, and fold any attacker-side numeric into the one accumulator. Through the
                // framework-level helper, so a gen-4 verb doing the same cannot drift from this.
                for (IDamageMetadata m : metadata.values())
                    IDamageMetadata.apply(damage, m, ctx.caster, ctx.targets[i]);
            }
            // Opt out of item-default fusion: the held weapon's descriptors won't be stamped/merged.
            if (overrideItemMetadata) damage.putMetaObject(DamageMetadataItems.SUPPRESS, Boolean.TRUE);
            if (ctx.hasHitLocation[i]) damage.putMetaObject(Damage.HIT_LOCATION, ctx.hitLocations[i]);
            if (ctx.fromTrigger) damage.putMetaObject(TRIGGER_DAMAGE, Boolean.TRUE);
            // Vanilla hit feedback: the engine's own damage systems place these at the
            // HIT_LOCATION, oriented back toward the attacker — exactly like base melee.
            if (impactParticlesMeta != null) damage.putMetaObject(Damage.IMPACT_PARTICLES, impactParticlesMeta);
            if (impactSound > 0) damage.putMetaObject(Damage.IMPACT_SOUND_EFFECT, new Damage.SoundEffect(impactSound));
            // Before dispatch: the pipeline's knockback contributors only see what is already
            // stamped on the event (same ordering native melee uses).
            if (knockback != null) knockback.apply(ctx, ctx.targets[i], damage);
            ctx.commandBuffer.invoke(ctx.targets[i], damage);
            if (AbilityDebug.enabled())
            {
                report(ctx, ctx.targets[i], damage);
                markHit(ctx, ctx.targets[i], i);
            }
        }
    }

    /** A red world marker at each damaged target's hit point — see where the cut lands (/aaf debug). */
    private static void markHit(AbilityContext ctx, Ref<EntityStore> target, int index)
    {
        if (ctx.world == null) return;
        Vector3d at;
        if (ctx.hasHitLocation[index])
        {
            Vector4d loc = ctx.hitLocations[index];
            at = new Vector3d(loc.x, loc.y, loc.z);
        }
        else
        {
            TransformComponent transform = ctx.commandBuffer.getComponent(target, TransformComponent.getComponentType());
            if (transform == null) return;
            at = new Vector3d(transform.getPosition());
        }
        AbilityDebug.marker(ctx.world, at, DebugUtils.COLOR_RED);
    }

    /** Damage events dispatch synchronously, so the event now carries the pipeline's verdict. */
    private static void report(AbilityContext ctx, Ref<EntityStore> target, Damage damage)
    {
        PlayerRef player = ctx.commandBuffer.getComponent(ctx.caster, PlayerRef.getComponentType());
        if (player == null) return;

        DamageCause resolved = damage.getCause();
        player.sendMessage(com.hypixel.hytale.server.core.Message.raw("[aaf] " + ctx.program.id + " -> entity " + target.getIndex()
                + ": " + damage.getAmount() + " " + (resolved != null ? resolved.getId() : "?")
                + (damage.isCancelled() ? " (CANCELLED)" : "")));
    }

    static
    {
        CODEC = BuilderCodec.builder(DealDamageAction.class, DealDamageAction::new)
                .append(new KeyedCodec<>("Base", ScaledFloat.CODEC, true), (a, v) -> a.base = v, a -> a.base)
                .documentation("Damage amount; scales per level.").add()
                .append(new KeyedCodec<>("Cause", Codec.STRING), (a, v) -> a.causeId = v, a -> a.causeId)
                .documentation("Damage cause asset id, e.g. Physical.").add()
                .append(new KeyedCodec<>("ChargeScale", Codec.BOOLEAN), (a, v) -> a.chargeScale = v, a -> a.chargeScale)
                .documentation("Multiply the amount by the charge fraction (Charge phase).").add()
                .append(new KeyedCodec<>("Calculator", CalculatorRef.CODEC), (a, v) -> a.calculator = v, a -> a.calculator)
                .documentation("Optional runtime multiplier on Base: a named calculator or an inline {\"Type\": ...} object, computed per target.").add()
                .append(new KeyedCodec<>("ImpactParticles", WorldParticle.ARRAY_CODEC), (a, v) -> a.impactParticles = v, a -> a.impactParticles)
                .documentation("Engine WorldParticles attached as IMPACT_PARTICLES damage meta — the VANILLA hit-VFX " + "pipeline spawns them at the exact hit location, oriented back toward the attacker, with prediction " + "filtering. E.g. [ { \"SystemId\": \"Impact_Unarmed\" } ].").add()
                .append(new KeyedCodec<>("ImpactSound", Codec.STRING), (a, v) -> a.impactSoundId = v, a -> a.impactSoundId)
                .documentation("Sound event attached as IMPACT_SOUND_EFFECT damage meta — played at the hit location by the vanilla pipeline.").add()
                .append(new KeyedCodec<>("Metadata", AbilityRegistries.DAMAGE_METADATA_CODEC), (a, v) -> a.metadata = v, a -> a.metadata)
                .documentation("Damage descriptors stamped on each hit, keyed by id (e.g. { \"Arcane\": { \"DamageType\": \"Sharp\" } }). " + "Read by content reduction/boost systems; an attacker-side numeric one also folds into the damage via its contribute hook.").add()
                .append(new KeyedCodec<>("Knockback", DamageKnockback.CODEC), (a, v) -> a.knockback = v, a -> a.knockback)
                .documentation("The shove this hit carries, published on the damage event as KNOCKBACK_COMPONENT so armour, "
                    + "wielding and content systems can scale, cancel or REVERSE it (a negative factor pulls the target in) "
                    + "without the ability being re-authored. e.g. { \"Forward\": 0.4, \"Up\": 0.08, \"NpcScale\": 7.5 }.").add()
                .append(new KeyedCodec<>("OverrideItemMetadata", Codec.BOOLEAN), (a, v) -> a.overrideItemMetadata = v, a -> a.overrideItemMetadata)
                .documentation("When true, the hit carries ONLY this ability's Metadata — a held weapon's item-default descriptors are NOT fused in. Default false = fuse item defaults with the ability's (ability wins on conflicts).").add()
                .build();
    }
}
