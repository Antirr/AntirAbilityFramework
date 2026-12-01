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
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.core.vfx.ParticleColors;
import me.antir.abilityframework.builtin.ability3.core.vfx.Vfx;
import org.joml.Vector3f;

/**
 * A swing trail mounted on the wielder's weapon, tinted per cast. It rides the model-particle
 * channel (the same {@link SpawnModelParticles} path {@link SpawnModelParticleAction} uses), so
 * the streak follows the weapon through the swing and can be recoloured per hit via {@code Color}.
 *
 * <p><b>Why not the engine's native Trail?</b> Engine {@code Trail} assets are texture-based and
 * are only delivered by triggering an interaction (there is no standalone trail-spawn packet, and
 * no per-spawn tint). So for a coloured, code-driven weapon streak this mounts a trail-shaped
 * particle system on the weapon node. If a fixed, authored trail texture is wanted instead, trigger
 * an interaction that declares {@code Effects.Trails} via {@code RunInteraction}.
 *
 * <p>Defaults are weapon-oriented: it mounts on {@code PrimaryItem} and follows the model.
 *
 * <pre>{ "Type": "WeaponTrail", "Particle": "Vfx_Sword_Trail", "Node": "Handle", "Color": "#33ccff" }</pre>
 */
public class WeaponTrailAction implements Action
{
    public static final BuilderCodec<WeaponTrailAction> CODEC = BuilderCodec.builder(WeaponTrailAction.class, WeaponTrailAction::new)
        .append(new KeyedCodec<>("Particle", Codec.STRING, true), (a, v) -> a.particleId = v != null ? v : "", a -> a.particleId)
        .documentation("Trail-shaped particle system id mounted on the weapon.")
        .add()
        .append(new KeyedCodec<>("Node", Codec.STRING), (a, v) -> a.bone = v, a -> a.bone)
        .documentation("Weapon model node the trail mounts on (e.g. \"Handle\"); omit for the whole item.")
        .add()
        .append(new KeyedCodec<>("Part", new EnumCodec<>(EntityPart.class)), (a, v) -> a.part = v != null ? v : EntityPart.PrimaryItem, a -> a.part)
        .documentation("Which model the trail rides; defaults to the held weapon (PrimaryItem).")
        .add()
        .append(new KeyedCodec<>("Color", Codec.STRING), (a, v) -> a.colorSpec = v != null ? v : "", a -> a.colorSpec)
        .documentation("Hex tint #RRGGBB or a named preset; overrides the system's own colours. Omit for none.")
        .add()
        .append(new KeyedCodec<>("Scale", ScaledFloat.CODEC), (a, v) -> a.scale = v, a -> a.scale)
        .documentation("Trail scale; scales per level. Default 1.")
        .add()
        .append(new KeyedCodec<>("XOffset", ScaledFloat.CODEC), (a, v) -> a.xOffset = v, a -> a.xOffset).add()
        .append(new KeyedCodec<>("YOffset", ScaledFloat.CODEC), (a, v) -> a.yOffset = v, a -> a.yOffset).add()
        .append(new KeyedCodec<>("ZOffset", ScaledFloat.CODEC), (a, v) -> a.zOffset = v, a -> a.zOffset).add()
        .append(new KeyedCodec<>("Detached", Codec.BOOLEAN), (a, v) -> a.detached = v != null && v, a -> a.detached)
        .documentation("Detach at spawn pose instead of following the swing (default false).")
        .add()
        .append(new KeyedCodec<>("ExcludeCaster", Codec.BOOLEAN), (a, v) -> a.excludeCaster = v != null && v, a -> a.excludeCaster)
        .documentation("Don't show to the caster (first-person vs third-person exclusion).")
        .add()
        .append(new KeyedCodec<>("Range", ScaledFloat.CODEC), (a, v) -> a.range = v, a -> a.range).add()
        .append(new KeyedCodec<>("Target", Anchor.CODEC), (a, v) -> a.target = v != null ? v : Anchor.Caster, a -> a.target).add()
        .build();

    private String particleId = "";
    private String bone;
    private String colorSpec = "";
    private EntityPart part = EntityPart.PrimaryItem;
    private ScaledFloat scale = ScaledFloat.of(1.0f);
    private ScaledFloat xOffset = ScaledFloat.of(0.0f);
    private ScaledFloat yOffset = ScaledFloat.of(0.0f);
    private ScaledFloat zOffset = ScaledFloat.of(0.0f);
    private boolean detached;
    private boolean excludeCaster;
    private ScaledFloat range = ScaledFloat.of((float) ParticleUtil.DEFAULT_PARTICLE_DISTANCE);
    private Anchor target = Anchor.Caster;

    @Override
    public void link(LinkContext ctx)
    {
        if (particleId.isEmpty()) ctx.error("WeaponTrail is missing its \"Particle\"");
        scale.resolve(ctx, "Scale");
        xOffset.resolve(ctx, "XOffset");
        yOffset.resolve(ctx, "YOffset");
        zOffset.resolve(ctx, "ZOffset");
        range.resolve(ctx, "Range");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        switch (target)
        {
            case Caster -> spawnOn(ctx, ctx.caster);
            case Self -> spawnOn(ctx, ctx.self);
            case Targets ->
            {
                for (int i = 0; i < ctx.targetCount; i++) spawnOn(ctx, ctx.targets[i]);
            }
        }
    }

    private void spawnOn(AbilityContext ctx, Ref<EntityStore> ref)
    {
        float xo = xOffset.value(ctx), yo = yOffset.value(ctx), zo = zOffset.value(ctx);
        Vector3f off = (xo != 0f || yo != 0f || zo != 0f) ? new Vector3f(xo, yo, zo) : null;
        Vfx.emitModelParticle(ctx.commandBuffer, ref, particleId, part, bone,
            ParticleColors.parse(colorSpec), ctx.scaled(scale), off, detached, false,
            range.value(ctx), excludeCaster ? ctx.caster : null);
    }
}
