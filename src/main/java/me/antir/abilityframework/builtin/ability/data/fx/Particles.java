package me.antir.abilityframework.builtin.ability.data.fx;

import com.hypixel.hytale.assetstore.map.DefaultAssetMap;
import com.hypixel.hytale.protocol.Color;
import com.hypixel.hytale.server.core.asset.type.particle.config.ParticleSystem;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;

import javax.annotation.Nullable;

/** Compile-time reads shared by the particle verbs. */
public final class Particles
{
    private Particles() {}

    /**
     * Whether the particle store knows this id. True when the store cannot be read: ids resolve
     * client-side, so an unreadable store means "cannot check", not "missing".
     */
    public static boolean known(@Nullable String id)
    {
        if (id == null || id.isEmpty()) return false;

        try
        {
            DefaultAssetMap<String, ParticleSystem> map = ParticleSystem.getAssetMap();
            return map == null || map.getAsset(id) != null;
        }
        catch (RuntimeException storeNotUp)
        {
            return true;
        }
    }

    /**
     * Reads {@code "Colour"} or {@code "Color"}, reporting an unparseable spec.
     *
     * @return the tint, or null when none was authored or the spec was unreadable
     */
    @Nullable
    public static Color colour(@Nullable BsonDocument config, AbilityCompile out)
    {
        String field = Bson.has(config, "Colour") ? "Colour" : "Color";
        if (!Bson.has(config, field)) return null;

        String spec = Bson.str(config, field, "");
        Color parsed = Tint.of(spec);
        if (parsed == null)
        {
            out.error(field, "'" + spec + "' is not a colour; write \"#RRGGBB\" or a registered name");
        }
        return parsed;
    }
}
