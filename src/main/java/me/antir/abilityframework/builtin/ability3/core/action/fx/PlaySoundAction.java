package me.antir.abilityframework.builtin.ability3.core.action.fx;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.SoundCategory;
import com.hypixel.hytale.server.core.asset.type.soundevent.config.SoundEvent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.tracker.NetworkId;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.SoundUtil;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import org.joml.Vector3d;

/**
 * Plays a sound event at/on the {@code Target} anchor (default: {@code Self}). The
 * sound id resolves to its asset index at link time.
 *
 * <p>{@code Mode}:
 * <ul>
 *   <li>{@code World} (default) — positional 3D at the anchor position (hit locations
 *       preferred for {@code Targets}).</li>
 *   <li>{@code Entity} — attached to the anchor entity, follows it as it moves.</li>
 *   <li>{@code Local} — 2D, sent only to the anchor player (UI/first-person style).</li>
 * </ul>
 *
 * <p>{@code Category} picks the client mixer bus ({@code SFX} default); {@code Entity}
 * mode ignores it (that packet carries no category). There is no discrete stop-sound
 * packet, so looping sounds can't be cleared from here.
 *
 * <p>JSON: {@code {"Type": "PlaySound", "Sound": "Combat_Hit_Heavy", "Mode": "Entity",
 * "Target": "Targets", "Volume": 1.0, "Pitch": 1.0}}
 */
public class PlaySoundAction implements Action
{
    /** How the sound reaches listeners. */
    public enum Mode
    {
        World,
        Entity,
        Local;

        public static final EnumCodec<Mode> CODEC = new EnumCodec<>(Mode.class);
    }

    public static final BuilderCodec<PlaySoundAction> CODEC = BuilderCodec.builder(PlaySoundAction.class, PlaySoundAction::new)
        .append(new KeyedCodec<>("Sound", com.hypixel.hytale.codec.Codec.STRING, true), (a, v) -> a.soundId = v, a -> a.soundId).add()
        .append(new KeyedCodec<>("Volume", ScaledFloat.CODEC), (a, v) -> a.volume = v, a -> a.volume).add()
        .append(new KeyedCodec<>("Pitch", ScaledFloat.CODEC), (a, v) -> a.pitch = v, a -> a.pitch).add()
        .append(new KeyedCodec<>("Mode", Mode.CODEC), (a, v) -> a.mode = v != null ? v : Mode.World, a -> a.mode).add()
        .append(new KeyedCodec<>("Category", new EnumCodec<>(SoundCategory.class)), (a, v) -> a.category = v != null ? v : SoundCategory.SFX, a -> a.category)
        .documentation("Client mixer bus (SFX default); Entity mode ignores it.").add()
        .append(new KeyedCodec<>("Target", Anchor.CODEC), (a, v) -> a.target = v != null ? v : Anchor.Self, a -> a.target).add()
        .build();

    // The authored id (JSON or code); interned to the index in link.
    private String soundId;
    private int sound = Integer.MIN_VALUE;
    private ScaledFloat volume = ScaledFloat.of(1.0f);
    private ScaledFloat pitch = ScaledFloat.of(1.0f);
    private Mode mode = Mode.World;
    private SoundCategory category = SoundCategory.SFX;
    private Anchor target = Anchor.Self;

    public PlaySoundAction() {}

    /** Code-authoring: {@code new PlaySoundAction("SFX_Portal_Neutral_Open", Anchor.Caster)}. */
    public PlaySoundAction(String soundId, Anchor target)
    {
        this.soundId = soundId;
        this.target = target != null ? target : Anchor.Self;
    }

    // ---- code-authoring fluent setters ----------
    public PlaySoundAction target(Anchor target) { this.target = target != null ? target : Anchor.Self; return this; }
    public PlaySoundAction volume(float volume) { this.volume = ScaledFloat.of(volume); return this; }
    public PlaySoundAction pitch(float pitch) { this.pitch = ScaledFloat.of(pitch); return this; }
    public PlaySoundAction mode(Mode mode) { this.mode = mode != null ? mode : Mode.World; return this; }

    @Override
    public void link(LinkContext ctx)
    {
        if (soundId == null)
        {
            ctx.error("PlaySound is missing its \"Sound\"");
            return;
        }
        sound = ctx.assetIndex(SoundEvent.getAssetMap(), "sound event", "Sound", soundId);
        volume.resolve(ctx, "Volume");
        pitch.resolve(ctx, "Pitch");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        switch (target)
        {
            case Caster -> playOn(ctx, ctx.caster, -1);
            case Self -> playOn(ctx, ctx.self, -1);
            case Targets ->
            {
                for (int i = 0; i < ctx.targetCount; i++)
                    playOn(ctx, ctx.targets[i], i);
            }
        }
    }

    private void playOn(AbilityContext ctx, Ref<EntityStore> ref, int targetIndex)
    {
        if (ref == null || !ref.isValid()) return;

        switch (mode)
        {
            case World ->
            {
                Vector3d pos;
                if (targetIndex >= 0 && ctx.hasHitLocation[targetIndex])
                {
                    pos = new Vector3d(ctx.hitLocations[targetIndex].x(), ctx.hitLocations[targetIndex].y(), ctx.hitLocations[targetIndex].z());
                }
                else
                {
                    TransformComponent transform = ctx.commandBuffer.getComponent(ref, TransformComponent.getComponentType());
                    if (transform == null) return;
                    pos = transform.getPosition();
                }
                SoundUtil.playSoundEvent3d(sound, category, pos.x(), pos.y(), pos.z(), ctx.scaled(volume), ctx.scaled(pitch), ctx.commandBuffer);
            }
            case Entity ->
            {
                NetworkId net = ctx.commandBuffer.getComponent(ref, NetworkId.getComponentType());
                if (net != null) SoundUtil.playSoundEventEntity(sound, net.getId(), ctx.scaled(volume), ctx.scaled(pitch), ctx.commandBuffer);
            }
            case Local ->
            {
                PlayerRef player = ctx.commandBuffer.getComponent(ref, PlayerRef.getComponentType());
                if (player != null) SoundUtil.playSoundEvent2dToPlayer(player, sound, category, ctx.scaled(volume), ctx.scaled(pitch));
            }
        }
    }
}
