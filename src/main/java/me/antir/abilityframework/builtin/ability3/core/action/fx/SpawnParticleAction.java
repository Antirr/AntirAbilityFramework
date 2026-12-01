package me.antir.abilityframework.builtin.ability3.core.action.fx;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.core.vfx.ParticleColors;
import me.antir.abilityframework.builtin.ability3.core.vfx.Vfx;
import org.joml.Vector3d;

/**
 * Spawns a world-space particle/VFX system at the {@code Target} anchor position
 * (default: {@code Self}), broadcast to nearby players. Inside {@code ForEachTarget}
 * with {@code "Target": "Targets"}, hit locations are preferred over entity positions —
 * impact VFX land where the hit landed.
 *
 * <p>The particle id is not validated server-side ({@code ParticleSystem} has no indexed
 * server map and ids may be client-pack-only); a typo'd id fails silently on the client.
 *
 * <p>JSON: {@code {"Type": "SpawnParticle", "Particle": "Vfx_Explosion_Default",
 * "Scale": 1.5, "YOffset": 0.0, "UseCasterRotation": true, "ExcludeCaster": false}}
 */
public class SpawnParticleAction implements Action
{
    public static final BuilderCodec<SpawnParticleAction> CODEC = BuilderCodec.builder(SpawnParticleAction.class, SpawnParticleAction::new)
        .append(new KeyedCodec<>("Particle", Codec.STRING, true), (a, v) -> a.particleId = v != null ? v : "", a -> a.particleId).add()
        .append(new KeyedCodec<>("YOffset", ScaledFloat.CODEC), (a, v) -> a.yOffset = v, a -> a.yOffset).add()
        .append(new KeyedCodec<>("Scale", ScaledFloat.CODEC), (a, v) -> a.scale = v, a -> a.scale)
        .documentation("Particle system scale; scales per level. Default 1.").add()
        .append(new KeyedCodec<>("Color", Codec.STRING), (a, v) -> a.colorSpec = v != null ? v : "", a -> a.colorSpec)
        .documentation("Hex tint #RRGGBB or a named preset (gold/cyan/lapse/reversal/hollow); overrides the system's own colours. Omit for none.").add()
        .append(new KeyedCodec<>("Yaw", ScaledFloat.CODEC), (a, v) -> a.yaw = v, a -> a.yaw).add()
        .append(new KeyedCodec<>("Pitch", ScaledFloat.CODEC), (a, v) -> a.pitch = v, a -> a.pitch).add()
        .append(new KeyedCodec<>("Roll", ScaledFloat.CODEC), (a, v) -> a.roll = v, a -> a.roll).add()
        .append(new KeyedCodec<>("UseCasterRotation", Codec.BOOLEAN), (a, v) -> a.useCasterRotation = v != null && v, a -> a.useCasterRotation)
        .documentation("Orient the system with the caster's head rotation instead of Yaw/Pitch/Roll.").add()
        .append(new KeyedCodec<>("FaceCaster", Codec.BOOLEAN), (a, v) -> a.faceCaster = v != null && v, a -> a.faceCaster)
        .documentation("Yaw from the spawn position back toward the caster (the engine's impact-particle orientation); overrides other rotation.").add()
        .append(new KeyedCodec<>("MaxDuration", ScaledFloat.CODEC), (a, v) -> a.maxDuration = v, a -> a.maxDuration)
        .documentation("Lifetime cap in seconds; 0 = the system's own lifetime.").add()
        .append(new KeyedCodec<>("ExcludeCaster", Codec.BOOLEAN), (a, v) -> a.excludeCaster = v != null && v, a -> a.excludeCaster)
        .documentation("Don't show the effect to the caster (first-person exclusion).").add()
        .append(new KeyedCodec<>("Target", Anchor.CODEC), (a, v) -> a.target = v != null ? v : Anchor.Self, a -> a.target).add()
        .build();

    private String particleId = "";
    private ScaledFloat yOffset = ScaledFloat.of(0.0f);
    private String colorSpec = "";
    private ScaledFloat scale = ScaledFloat.of(1.0f);
    private ScaledFloat yaw = ScaledFloat.of(0.0f);
    private ScaledFloat pitch = ScaledFloat.of(0.0f);
    private ScaledFloat roll = ScaledFloat.of(0.0f);
    private boolean useCasterRotation;
    private boolean faceCaster;
    private ScaledFloat maxDuration = ScaledFloat.of(0.0f);
    private boolean excludeCaster;
    private Anchor target = Anchor.Self;

    public SpawnParticleAction() {}

    /** Code-authoring: {@code new SpawnParticleAction("VoidImpact").color("cyan").target(Anchor.Targets)}. */
    public SpawnParticleAction(String particleId) { this.particleId = particleId != null ? particleId : ""; }

    // ---- code-authoring fluent setters ----------
    public SpawnParticleAction target(Anchor target) { this.target = target != null ? target : Anchor.Self; return this; }
    public SpawnParticleAction color(String colorSpec) { this.colorSpec = colorSpec != null ? colorSpec : ""; return this; }
    public SpawnParticleAction scale(float scale) { this.scale = ScaledFloat.of(scale); return this; }
    public SpawnParticleAction yOffset(double yOffset) { this.yOffset = ScaledFloat.of((float) yOffset); return this; }
    public SpawnParticleAction faceCaster(boolean faceCaster) { this.faceCaster = faceCaster; return this; }

    @Override
    public void link(LinkContext ctx)
    {
        if (particleId.isEmpty()) ctx.error("SpawnParticle is missing its \"Particle\"");
        yOffset.resolve(ctx, "YOffset");
        scale.resolve(ctx, "Scale");
        yaw.resolve(ctx, "Yaw");
        pitch.resolve(ctx, "Pitch");
        roll.resolve(ctx, "Roll");
        maxDuration.resolve(ctx, "MaxDuration");
        maxDuration.validateRange(ctx, "MaxDuration", 0.0f, 3600.0f);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        switch (target) {
            case Caster -> spawnAt(ctx, positionOf(ctx, ctx.caster), true);
            case Self -> spawnAt(ctx, ctx.originOverride != null ? new Vector3d(ctx.originOverride) : positionOf(ctx, ctx.self), true);
            case Targets ->
            {
                for (int i = 0; i < ctx.targetCount; i++)
                {
                    // A hit location IS the exact impact point — YOffset only lifts the
                    // entity-position fallback (which sits at the feet).
                    if (ctx.hasHitLocation[i])
                        spawnAt(ctx, new Vector3d(ctx.hitLocations[i].x(), ctx.hitLocations[i].y(), ctx.hitLocations[i].z()), false);
                    else spawnAt(ctx, positionOf(ctx, ctx.targets[i]), true);
                }
            }
        }
    }

    private static Vector3d positionOf(AbilityContext ctx, Ref<EntityStore> ref) {
        return Vfx.entityPosition(ctx.commandBuffer, ref);
    }

    private void spawnAt(AbilityContext ctx, Vector3d pos, boolean applyYOffset)
    {
        if (pos == null) return;

        if (applyYOffset) {
            float yOffsetV = yOffset.value(ctx);
            if (yOffsetV != 0f) pos.add(0d, yOffsetV, 0d);
        }

        float rYaw = yaw.value(ctx), rPitch = pitch.value(ctx), rRoll = roll.value(ctx);
        if (useCasterRotation)
        {
            HeadRotation head = ctx.commandBuffer.getComponent(ctx.caster, HeadRotation.getComponentType());
            if (head != null)
            {
                Rotation3f rot = head.getRotation();
                rYaw = rot.yaw();
                rPitch = rot.pitch();
                rRoll = rot.roll();
            }
        }
        if (faceCaster)
        {
            // Yaw points from the spawn position back to the caster (the engine's
            // impact-particle orientation: atan2(casterX - hitX, casterZ - hitZ)); pitch/roll flat.
            Vector3d casterPos = positionOf(ctx, ctx.caster);
            if (casterPos != null)
            {
                rYaw = (float) Math.atan2(casterPos.x - pos.x, casterPos.z - pos.z);
                rPitch = 0f;
                rRoll = 0f;
            }
        }

        Vfx.spawnWorld(ctx.commandBuffer, excludeCaster ? ctx.caster : null, pos, particleId,
            rYaw, rPitch, rRoll, ctx.scaled(scale), ParticleColors.parse(colorSpec),
            ctx.scaled(maxDuration), ParticleUtil.DEFAULT_PARTICLE_DISTANCE);
    }
}
