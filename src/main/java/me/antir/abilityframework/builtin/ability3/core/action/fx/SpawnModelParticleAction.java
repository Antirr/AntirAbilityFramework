package me.antir.abilityframework.builtin.ability3.core.action.fx;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.EntityPart;
import com.hypixel.hytale.protocol.packets.entities.SpawnModelParticles;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.core.vfx.ParticleColors;
import me.antir.abilityframework.builtin.ability3.core.vfx.Vfx;
import org.joml.Vector3f;

/**
 * Spawns a particle system <em>attached to an entity's model</em> — the high-fidelity
 * VFX path the engine's interaction Effects use for bone-mounted particles, reproduced
 * off a plain {@link SpawnModelParticles} packet (no interaction asset required). Unlike
 * {@link SpawnParticleAction} (world-space at a fixed position), this rides the anchor
 * entity's model and, unless {@code Detached}, follows it as it animates.
 *
 * <p>{@code Bone} mounts on a named model node (e.g. a hand bone); omit for the whole
 * model. {@code Part} chooses Self (default) / PrimaryItem / SecondaryItem. A finite
 * system ends on its own; a looping/attached one has no natural end, so {@code "Clear":
 * true} sends a stop packet for that same id/part/bone instead of spawning — the way an
 * effect that lives for the duration of a cast (a weapon glow) is torn down when it ends.
 *
 * <p>JSON: {@code {"Type": "SpawnModelParticle", "Particle": "Vfx_Swing_Trail",
 * "Bone": "R-Hand", "Scale": 1.0, "Detached": false}}
 */
public class SpawnModelParticleAction implements Action
{
    public static final BuilderCodec<SpawnModelParticleAction> CODEC = BuilderCodec.builder(SpawnModelParticleAction.class, SpawnModelParticleAction::new)
        .append(new KeyedCodec<>("Particle", Codec.STRING, true), (a, v) -> a.particleId = v != null ? v : "", a -> a.particleId).add()
        .append(new KeyedCodec<>("Bone", Codec.STRING), (a, v) -> a.bone = v, a -> a.bone)
        .documentation("Model node the system mounts on; omit for the whole model.").add()
        .append(new KeyedCodec<>("Part", new EnumCodec<>(EntityPart.class)), (a, v) -> a.part = v != null ? v : EntityPart.Self, a -> a.part).add()
        .append(new KeyedCodec<>("Scale", ScaledFloat.CODEC), (a, v) -> a.scale = v, a -> a.scale)
        .documentation("Particle system scale; scales per level. Default 1.").add()
        .append(new KeyedCodec<>("Color", Codec.STRING), (a, v) -> a.colorSpec = v != null ? v : "", a -> a.colorSpec)
        .documentation("Hex tint #RRGGBB or a named preset (gold/cyan/lapse/reversal/hollow); overrides the system's own colours. Omit for none.").add()
        .append(new KeyedCodec<>("XOffset", ScaledFloat.CODEC), (a, v) -> a.xOffset = v, a -> a.xOffset).add()
        .append(new KeyedCodec<>("YOffset", ScaledFloat.CODEC), (a, v) -> a.yOffset = v, a -> a.yOffset).add()
        .append(new KeyedCodec<>("ZOffset", ScaledFloat.CODEC), (a, v) -> a.zOffset = v, a -> a.zOffset).add()
        .append(new KeyedCodec<>("Yaw", ScaledFloat.CODEC), (a, v) -> a.yaw = v, a -> a.yaw)
        .documentation("Rotation offset of the attached system in degrees (native ModelParticle RotationOffset — the dash trails use Roll 90 / Pitch 180 to orient their streaks).").add()
        .append(new KeyedCodec<>("Pitch", ScaledFloat.CODEC), (a, v) -> a.pitch = v, a -> a.pitch).add()
        .append(new KeyedCodec<>("Roll", ScaledFloat.CODEC), (a, v) -> a.roll = v, a -> a.roll).add()
        .append(new KeyedCodec<>("Detached", Codec.BOOLEAN), (a, v) -> a.detached = v != null && v, a -> a.detached)
        .documentation("Detach at spawn pose instead of following the model (default false).").add()
        .append(new KeyedCodec<>("Clear", Codec.BOOLEAN), (a, v) -> a.clear = v != null && v, a -> a.clear)
        .documentation("Stop a previously-spawned attached system of this id/part/bone instead of spawning one (default false).").add()
        .append(new KeyedCodec<>("ExcludeCaster", Codec.BOOLEAN), (a, v) -> a.excludeCaster = v != null && v, a -> a.excludeCaster)
        .documentation("Don't show the effect to the caster (first-person vs third-person exclusion).").add()
        .append(new KeyedCodec<>("Range", ScaledFloat.CODEC), (a, v) -> a.range = v, a -> a.range).add()
        .append(new KeyedCodec<>("Target", Anchor.CODEC), (a, v) -> a.target = v != null ? v : Anchor.Self, a -> a.target).add()
        .build();

    private String particleId = "";
    private String bone;
    private String colorSpec = "";
    private EntityPart part = EntityPart.Self;
    private ScaledFloat scale = ScaledFloat.of(1.0f);
    private ScaledFloat xOffset = ScaledFloat.of(0.0f);
    private ScaledFloat yOffset = ScaledFloat.of(0.0f);
    private ScaledFloat zOffset = ScaledFloat.of(0.0f);
    private ScaledFloat yaw = ScaledFloat.of(0.0f);
    private ScaledFloat pitch = ScaledFloat.of(0.0f);
    private ScaledFloat roll = ScaledFloat.of(0.0f);
    private boolean detached;
    private boolean clear;
    private boolean excludeCaster;
    private ScaledFloat range = ScaledFloat.of((float) ParticleUtil.DEFAULT_PARTICLE_DISTANCE);
    private Anchor target = Anchor.Self;

    public SpawnModelParticleAction() {}

    /** Code-authoring: {@code new SpawnModelParticleAction("Potion_Health_Implosion").target(Anchor.Self).scale(0.8f)}. */
    public SpawnModelParticleAction(String particleId) { this.particleId = particleId != null ? particleId : ""; }

    public SpawnModelParticleAction target(Anchor target) { this.target = target != null ? target : Anchor.Self; return this; }
    public SpawnModelParticleAction scale(float scale) { this.scale = ScaledFloat.of(scale); return this; }
    public SpawnModelParticleAction yOffset(float yOffset) { this.yOffset = ScaledFloat.of(yOffset); return this; }

    @Override
    public void link(LinkContext ctx)
    {
        if (particleId.isEmpty()) ctx.error("SpawnModelParticle is missing its \"Particle\"");
        scale.resolve(ctx, "Scale");
        xOffset.resolve(ctx, "XOffset");
        yOffset.resolve(ctx, "YOffset");
        zOffset.resolve(ctx, "ZOffset");
        yaw.resolve(ctx, "Yaw");
        pitch.resolve(ctx, "Pitch");
        roll.resolve(ctx, "Roll");
        range.resolve(ctx, "Range");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        switch (target) {
            case Caster -> spawnOn(ctx, ctx.caster);
            case Self -> spawnOn(ctx, ctx.self);
            case Targets ->
            {
                for (int i = 0; i < ctx.targetCount; i++)
                    spawnOn(ctx, ctx.targets[i]);
            }
        }
    }

    private void spawnOn(AbilityContext ctx, Ref<EntityStore> ref)
    {
        float xo = xOffset.value(ctx), yo = yOffset.value(ctx), zo = zOffset.value(ctx);
        Vector3f off = (xo != 0f || yo != 0f || zo != 0f) ? new Vector3f(xo, yo, zo) : null;
        float ya = yaw.value(ctx), pi = pitch.value(ctx), ro = roll.value(ctx);
        com.hypixel.hytale.protocol.Direction rotation = (ya != 0f || pi != 0f || ro != 0f)
            ? new com.hypixel.hytale.protocol.Direction(ya, pi, ro) : null;
        Vfx.emitModelParticle(ctx.commandBuffer, ref, particleId, part, bone,
            ParticleColors.parse(colorSpec), ctx.scaled(scale), off, rotation, detached, clear,
            range.value(ctx), excludeCaster ? ctx.caster : null);
    }
}
