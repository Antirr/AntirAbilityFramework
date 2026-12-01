package me.antir.abilityframework.builtin.ability3.core.action.fx;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.packets.camera.CameraShakeEffect;
import com.hypixel.hytale.server.core.asset.type.camera.CameraEffect;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.PlayerUtil;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Broadcasts a camera-shake {@link CameraEffect} anchored on the {@code Target} anchor
 * (default: {@code Self}): the anchor player (if any) plus every player who can
 * currently see the anchor feels the shake. {@code Intensity} is optional — omitted
 * means the effect's own default.
 *
 * <p>JSON: {@code {"Type": "CameraShake", "Effect": "Explosion_Small", "Intensity": 1.0}}
 */
public class CameraShakeAction implements Action
{
    public static final BuilderCodec<CameraShakeAction> CODEC = BuilderCodec.builder(CameraShakeAction.class, CameraShakeAction::new)
        .append(new KeyedCodec<>("Effect", Codec.STRING, true), (a, v) -> a.effectId = v, a -> a.effectId).add()
        .append(new KeyedCodec<>("Intensity", ScaledFloat.CODEC), (a, v) -> a.intensity = v, a -> a.intensity)
        .documentation("Optional intensity override; omitted = the effect's default. Scales per level.").add()
        .append(new KeyedCodec<>("Target", Anchor.CODEC), (a, v) -> a.target = v != null ? v : Anchor.Self, a -> a.target).add()
        .append(new KeyedCodec<>("Observers", Codec.BOOLEAN), (a, v) -> a.observers = v, a -> a.observers)
        .documentation("Also shake every player who can see the anchor (default true). False = only the anchor player feels it — first-person feedback that stays silent when an NPC is the anchor.").add()
        .build();

    // The authored id (JSON or code); interned to the index in link.
    private String effectId;
    private int effect = Integer.MIN_VALUE;
    private ScaledFloat intensity;
    private Anchor target = Anchor.Self;
    private boolean observers = true;

    public CameraShakeAction() {}

    /** Code-authoring: {@code new CameraShakeAction("Impact_Light").target(Anchor.Caster)}. */
    public CameraShakeAction(String effectId) { this.effectId = effectId; }

    public CameraShakeAction target(Anchor target) { this.target = target != null ? target : Anchor.Self; return this; }

    @Override
    public void link(LinkContext ctx)
    {
        if (effectId == null)
        {
            ctx.error("CameraShake is missing its \"Effect\"");
            return;
        }
        effect = ctx.assetIndex(CameraEffect.getAssetMap(), "camera effect", "Effect", effectId);
        if (intensity != null) intensity.resolve(ctx, "Intensity");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        switch (target)
        {
            case Caster -> shakeAround(ctx, ctx.caster);
            case Self -> shakeAround(ctx, ctx.self);
            case Targets ->
            {
                for (int i = 0; i < ctx.targetCount; i++)
                    shakeAround(ctx, ctx.targets[i]);
            }
        }
    }

    private void shakeAround(AbilityContext ctx, Ref<EntityStore> anchor)
    {
        if (anchor == null || !anchor.isValid()) return;

        CameraEffect asset = CameraEffect.getAssetMap().getAsset(effect);
        if (asset == null) return;

        CameraShakeEffect packet = intensity != null ? asset.createCameraShakePacket(ctx.scaled(intensity)) : asset.createCameraShakePacket();
        // The anchor player (not in their own viewer set) plus — unless Observers is off —
        // every player who can see the anchor.
        PlayerRef anchorPlayer = ctx.commandBuffer.getComponent(anchor, PlayerRef.getComponentType());
        if (anchorPlayer != null) anchorPlayer.getPacketHandler().writeNoCache(packet);
        if (observers)
            PlayerUtil.forEachPlayerThatCanSeeEntity(anchor, (playerRef, playerRefComponent,
          ca) -> playerRefComponent.getPacketHandler().writeNoCache(packet), ctx.commandBuffer);
    }
}
