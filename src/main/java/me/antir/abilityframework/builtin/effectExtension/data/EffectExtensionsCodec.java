package me.antir.abilityframework.builtin.effectExtension.data;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.schema.SchemaContext;
import com.hypixel.hytale.codec.schema.config.ObjectSchema;
import com.hypixel.hytale.codec.schema.config.Schema;
import com.hypixel.hytale.codec.util.RawJsonReader;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * Codec for an effect's {@value EffectExtensionAsset#EXTENSIONS_KEY} block — a heterogeneous
 * {@code { "LimbAffliction": {…}, "Stacking": {…} }} map — decoded into TYPED
 * {@link IEffectExtension} values (or arrays of them) at load time via the per-key codecs registered
 * in {@link EffectExtensions}.
 *
 * <p>A direct counterpart of the item-side {@code ItemExtensionsCodec}, and shared by BOTH effect
 * extension sources: the inline block inside an {@code Entity/Effects} JSON, and the standalone
 * {@code EffectExtensions/<effectId>.json} override. One codec means an extension type is written
 * once and is authorable either way.
 *
 * <p>Keys with no registered type are skipped. Nothing raw is retained — the asset stores the typed
 * map, so reads are a plain lookup with no on-demand BSON decode.
 *
 * <p>Decode depends on the extension registry being populated first; that holds because plugins
 * register in {@code setup()}, which runs before any asset is loaded.
 */
final class EffectExtensionsCodec implements Codec<Map<String, Object>>
{
    static final EffectExtensionsCodec INSTANCE = new EffectExtensionsCodec();

    private EffectExtensionsCodec() {}

    @Nullable
    @Override
    public Map<String, Object> decode(@Nullable BsonValue value, ExtraInfo extraInfo)
    {
        if (value == null || !value.isDocument()) return null;
        BsonDocument doc = value.asDocument();

        Map<String, Object> out = null;
        for (String key : doc.keySet())
        {
            KeyedCodec<?> codec = EffectExtensions.codecForKey(key);
            if (codec == null) continue; // not a registered extension key — ignore

            Object decoded = codec.getOrNull(doc, extraInfo);
            if (decoded != null)
            {
                if (out == null) out = new HashMap<>();
                out.put(key, decoded);
            }
        }
        return out;
    }

    @Override
    public BsonValue encode(@Nullable Map<String, Object> map, ExtraInfo extraInfo)
    {
        BsonDocument doc = new BsonDocument();
        if (map != null)
        {
            for (Map.Entry<String, Object> entry : map.entrySet())
            {
                @SuppressWarnings("unchecked")
                KeyedCodec<Object> codec = (KeyedCodec<Object>) EffectExtensions.codecForKey(entry.getKey());
                if (codec != null) codec.put(doc, entry.getValue(), extraInfo);
            }
        }
        return doc;
    }

    @Nullable
    @Override
    public Map<String, Object> decodeJson(@Nonnull RawJsonReader reader, ExtraInfo extraInfo) throws IOException
    {
        // Stream-parse the object like BuilderCodec.decodeJson0, dispatching each key to its
        // registered child codec's (non-deprecated) decodeJson and skipping unregistered keys.
        // Avoids the deprecated RawJsonReader.readBsonValue the Codec default would use.
        reader.expect('{');
        reader.consumeWhiteSpace();

        Map<String, Object> out = null;
        if (!reader.tryConsume('}'))
        {
            while (true)
            {
                String key = reader.readString();
                reader.consumeWhiteSpace();
                reader.expect(':');
                reader.consumeWhiteSpace();

                KeyedCodec<?> codec = EffectExtensions.codecForKey(key);
                if (codec == null)
                {
                    reader.skipValue();
                }
                else
                {
                    extraInfo.pushKey(key, reader);
                    Object decoded;
                    try
                    {
                        decoded = codec.getChildCodec().decodeJson(reader, extraInfo);
                    }
                    finally
                    {
                        extraInfo.popKey();
                    }
                    if (decoded != null)
                    {
                        if (out == null) out = new HashMap<>();
                        out.put(key, decoded);
                    }
                }

                reader.consumeWhiteSpace();
                if (reader.tryConsumeOrExpect('}', ',')) return out;
                reader.consumeWhiteSpace();
            }
        }
        return out;
    }

    @Nonnull
    @Override
    public Schema toSchema(@Nonnull SchemaContext context)
    {
        // Dynamic open map of registered extensions; schema generation is dev-tooling only.
        ObjectSchema schema = new ObjectSchema();
        schema.setAdditionalProperties(true);
        return schema;
    }
}
