package me.antir.abilityframework.builtin.ability.data.actions.visual;

import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.Position;
import com.hypixel.hytale.protocol.SoundCategory;
import com.hypixel.hytale.protocol.packets.world.PlaySoundEvent2D;
import com.hypixel.hytale.protocol.packets.world.PlaySoundEvent3D;
import com.hypixel.hytale.protocol.packets.world.PlaySoundEventEntity;
import com.hypixel.hytale.server.core.asset.type.soundevent.config.SoundEvent;
import com.hypixel.hytale.server.core.modules.entity.tracker.NetworkId;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.fx.Audience;
import me.antir.abilityframework.builtin.ability.data.fx.Fx;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.constructEntity.Placement;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.joml.Vector3d;

import javax.annotation.Nullable;

/**
 * Plays a sound event.
 *
 * <pre>
 * { "PlaySound": "SFX_Avatar_Powers_Enable_Local" }
 * { "PlaySound": { "Sound": "Combat_Hit_Heavy", "Mode": "Entity", "Target": "Target" } }
 * { "PlaySound": { "Sound": "UI_Confirm", "Mode": "Local", "Volume": 0.6 } }
 * { "PlaySound": { "Sound": "SFX_Blast", "At": { "Look": { "Range": 16 } }, "Range": 40 } }
 * { "PlaySound": { "Sound": "SFX_Swing_Heavy", "Audience": "ThirdPerson" } }
 * </pre>
 *
 * {@code "Mode"} picks the packet:
 * <ul>
 * <li>{@code World} (default): positional at {@code "At"} (default: the subject), heard by
 *     {@code "Audience"} within range.</li>
 * <li>{@code Entity}: attached to the subject so it follows them. The packet has no category.</li>
 * <li>{@code Local}: unpositioned, sent only to the subject if a player. Cannot combine with
 *     {@code Audience: Others}.</li>
 * </ul>
 * The engine's local/world {@code InteractionEffects} pair is a {@code Local} entry plus a
 * {@code World, Audience: ThirdPerson} entry. {@code "Range"} overrides the asset's max distance.
 * There is no stop-sound packet: a sound that must end with a channel belongs in an entity effect.
 */
public final class Sound implements IAction
{
    private static final byte WORLD = 0;
    private static final byte ENTITY = 1;
    private static final byte LOCAL = 2;

    private final int soundIndex;
    private final byte mode;
    private final SoundCategory category;
    @Nullable
    private final Value volume;
    @Nullable
    private final Value pitch;
    private final Subject subject;
    private final Audience audience;
    private final Placement at;
    @Nullable
    private final Value range;

    public Sound(int soundIndex, byte mode, SoundCategory category, @Nullable Value volume,
                 @Nullable Value pitch, Subject subject, Audience audience, Placement at,
                 @Nullable Value range)
    {
        this.soundIndex = soundIndex;
        this.mode = mode;
        this.category = category;
        this.volume = volume;
        this.pitch = pitch;
        this.subject = subject;
        this.audience = audience;
        this.at = at;
        this.range = range;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String id = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Sound", "");
        if (id == null || id.isEmpty())
        {
            out.error("Sound", "a played sound names the sound event");
            return;
        }

        IndexedLookupTableAssetMap<String, SoundEvent> map = SoundEvent.getAssetMap();
        int index = map == null ? Integer.MIN_VALUE : map.getIndex(id);
        if (index == Integer.MIN_VALUE || index < 0)
        {
            out.error("Sound", "'" + id + "' is not a sound event");
            return;
        }

        byte mode = WORLD;
        if (Bson.has(config, "Mode"))
        {
            String authored = Bson.str(config, "Mode", "");
            if ("Entity".equalsIgnoreCase(authored)) mode = ENTITY;
            else if ("Local".equalsIgnoreCase(authored)) mode = LOCAL;
            else if (!"World".equalsIgnoreCase(authored))
            {
                out.error("Mode", "'" + authored + "' is not a sound mode; write \"World\","
                    + " \"Entity\" or \"Local\"");
                return;
            }
        }

        SoundCategory category = SoundCategory.SFX;
        if (Bson.has(config, "Category"))
        {
            category = Bson.enumOf(SoundCategory.class, config, "Category");
            if (category == null)
            {
                out.error("Category", "'" + Bson.str(config, "Category", "") + "' is not a sound category");
                return;
            }
        }

        Subject subject = Subject.of(config, "Target", out, Subject.Caster);
        Audience audience = Audience.of(config, "Audience", out, Audience.All);

        if (mode == LOCAL && audience == Audience.Others)
        {
            out.error("Audience", "a \"Local\" sound is only ever heard by its own subject;"
                + " for a sound everyone else hears, write \"Mode\": \"World\"");
            return;
        }

        Placement at = SpawnParticle.at(config, subject, out);

        out.emit(new Sound(index, mode, category,
            Bson.has(config, "Volume") ? out.value(Bson.get(config, "Volume"), "PlaySound.Volume", 1.0f) : null,
            Bson.has(config, "Pitch") ? out.value(Bson.get(config, "Pitch"), "PlaySound.Pitch", 1.0f) : null,
            subject, audience, at,
            Bson.has(config, "Range") ? out.value(Bson.get(config, "Range"), "PlaySound.Range", 0.0f) : null));
    }

    // ======================== EXECUTION ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> who = this.subject.resolve(ctx);

        float loudness = this.volume != null ? this.volume.get(ctx) : 1.0f;
        float tone = this.pitch != null ? this.pitch.get(ctx) : 1.0f;

        switch (this.mode)
        {
            case ENTITY ->
            {
                if (who == null) return;

                NetworkId networkId = ctx.getComponent(who, NetworkId.getComponentType());
                if (networkId == null) return;

                Fx.send(ctx, who, this.audience, Fx.positionOf(ctx, who), carry(ctx),
                    new PlaySoundEventEntity(this.soundIndex, networkId.getId(), loudness, tone));
            }
            case LOCAL ->
            {
                // Non-players get nothing (no fallback to a world sound).
                if (who == null) return;

                PlayerRef player = ctx.getComponent(who, PlayerRef.getComponentType());
                if (player != null)
                {
                    player.getPacketHandler().write(
                        new PlaySoundEvent2D(this.soundIndex, this.category, loudness, tone));
                }
            }
            default ->
            {
                if (who == null && this.audience == Audience.Self) return;

                Vector3d where = this.at.resolve(ctx);
                if (where == null) return;

                Fx.send(ctx, who, this.audience, where, carry(ctx),
                    new PlaySoundEvent3D(this.soundIndex, this.category, null,
                        new Position(where.x, where.y, where.z), loudness, tone));
            }
        }
    }

    /** The authored range, else the asset's max distance (what the engine's own sound paths use). */
    private double carry(AbilityContext ctx)
    {
        if (this.range != null)
        {
            double authored = this.range.get(ctx);
            if (authored > 0.0) return authored;
        }

        IndexedLookupTableAssetMap<String, SoundEvent> map = SoundEvent.getAssetMap();
        SoundEvent asset = map == null ? null : map.getAsset(this.soundIndex);
        return asset != null ? asset.getMaxDistance() : 0.0;
    }
}
