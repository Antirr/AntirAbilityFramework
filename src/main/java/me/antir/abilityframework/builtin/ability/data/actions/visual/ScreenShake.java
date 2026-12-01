package me.antir.abilityframework.builtin.ability.data.actions.visual;

import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.AccumulationMode;
import com.hypixel.hytale.protocol.packets.camera.CameraShakeEffect;
import com.hypixel.hytale.server.core.asset.type.camera.CameraEffect;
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
 * Shakes nearby players' cameras.
 *
 * <pre>
 * { "ScreenShake": "Impact_Light" }
 * { "ScreenShake": { "Effect": "Explosion_Small", "Intensity": "0.4 + 0.3 * $Charge" } }
 * { "ScreenShake": { "Effect": "Heavy_Slam", "Radius": 20, "Falloff": true, "Mode": "Sum" } }
 * { "ScreenShake": { "Effect": "Recoil", "Audience": "Self" } }
 * </pre>
 *
 * <ul>
 * <li>{@code "Effect"}: a {@code CameraEffect} asset, which owns the shake's shape.</li>
 * <li>{@code "Target"} is the anchor that {@code "Audience"} is measured from; only players have
 *     cameras, so {@code Audience: Self} on a mob reaches nobody. {@code "At"} overrides the
 *     position.</li>
 * <li>{@code "Intensity"}: fed through the asset's intensity curve (absent uses the asset default).</li>
 * <li>{@code "Radius"} (default {@link #DEFAULT_RADIUS}); {@code "Falloff"} (default off, as the
 *     engine) scales linearly to zero at the radius.</li>
 * <li>{@code "Mode"}: {@code Set}, {@code Sum} or {@code Average}; absent, the asset decides.</li>
 * </ul>
 */
public final class ScreenShake implements IAction
{
    /** Far shorter than particle view distance: a distant shake reads as a bug. */
    private static final float DEFAULT_RADIUS = 24.0f;

    private final int effect;
    @Nullable
    private final Value intensity;
    @Nullable
    private final AccumulationMode mode;
    private final Audience audience;
    private final Subject subject;
    private final Placement at;
    @Nullable
    private final Value radius;
    private final boolean falloff;

    public ScreenShake(int effect, @Nullable Value intensity, @Nullable AccumulationMode mode,
                       Audience audience, Subject subject, Placement at, @Nullable Value radius,
                       boolean falloff)
    {
        this.effect = effect;
        this.intensity = intensity;
        this.mode = mode;
        this.audience = audience;
        this.subject = subject;
        this.at = at;
        this.radius = radius;
        this.falloff = falloff;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String id = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Effect", "");
        if (id == null || id.isEmpty())
        {
            out.error("Effect", "a screen shake names the camera effect");
            return;
        }

        IndexedLookupTableAssetMap<String, CameraEffect> map = CameraEffect.getAssetMap();
        int index = map == null ? Integer.MIN_VALUE : map.getIndex(id);
        if (index == Integer.MIN_VALUE || index < 0)
        {
            out.error("Effect", "'" + id + "' is not a camera effect");
            return;
        }

        AccumulationMode mode = null;
        if (Bson.has(config, "Mode"))
        {
            mode = Bson.enumOf(AccumulationMode.class, config, "Mode");
            if (mode == null)
            {
                out.error("Mode", "'" + Bson.str(config, "Mode", "") + "' is not an accumulation mode;"
                    + " write \"Set\", \"Sum\" or \"Average\"");
                return;
            }
        }

        Subject subject = Subject.of(config, "Target", out, Subject.Caster);
        Placement at = SpawnParticle.at(config, subject, out);

        out.emit(new ScreenShake(index,
            Bson.has(config, "Intensity") ? out.value(Bson.get(config, "Intensity"), "ScreenShake.Intensity", 1.0f) : null,
            mode,
            Audience.of(config, "Audience", out, Audience.All),
            subject, at,
            Bson.has(config, "Radius") ? out.value(Bson.get(config, "Radius"), "ScreenShake.Radius", DEFAULT_RADIUS) : null,
            Bson.bool(config, "Falloff", false)));
    }

    // ======================== EXECUTION ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        CameraEffect asset = CameraEffect.getAssetMap().getAsset(this.effect);
        if (asset == null) return;

        Ref<EntityStore> who = this.subject.resolve(ctx);
        if (who == null && this.audience == Audience.Self) return;

        Vector3d centre = this.at.resolve(ctx);
        if (centre == null && this.audience != Audience.Self) return;

        CameraShakeEffect packet = this.intensity != null
            ? asset.createCameraShakePacket(this.intensity.get(ctx))
            : asset.createCameraShakePacket();
        if (this.mode != null) packet.mode = this.mode;

        double reach = this.radius != null ? Math.max(0.0, this.radius.get(ctx)) : DEFAULT_RADIUS;

        if (!this.falloff)
        {
            Fx.send(ctx, who, this.audience, centre, reach, packet);
            return;
        }

        // A per-viewer copy of the resolved packet; only the amplitude changes.
        float full = packet.intensity;
        Fx.each(ctx, who, this.audience, centre, reach, (player, distance) ->
        {
            float scaled = reach > 0.0 ? full * (float) Math.max(0.0, 1.0 - distance / reach) : full;
            if (scaled <= 0.0f) return;

            CameraShakeEffect felt = new CameraShakeEffect(packet);
            felt.intensity = scaled;
            player.getPacketHandler().writeNoCache(felt);
        });
    }
}
