package me.antir.abilityframework.builtin.ability3.data.data;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.schema.SchemaContext;
import com.hypixel.hytale.codec.schema.config.ObjectSchema;
import com.hypixel.hytale.codec.schema.config.Schema;
import com.hypixel.hytale.codec.util.RawJsonReader;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Codec for {@link AbilityData}'s persisted {@code "Extensions"} block — a heterogeneous
 * {@code { "rock_golem_summon=Taming": {…}, … }} map decoded into TYPED {@link IDataExtension}
 * values by resolving each key's TYPE SUFFIX through {@link DataExtensions#codecForKey}. The
 * {@code ItemExtensionsCodec} pattern with dynamic instance keys: nothing raw is retained, keys
 * whose type is unregistered are skipped (types register in setup, before any world loads, so that
 * only happens for removed types).
 */
public final class DataExtensionsCodec implements Codec<Map<String, IDataExtension>>
{
    public static final DataExtensionsCodec INSTANCE = new DataExtensionsCodec();

    private DataExtensionsCodec() {}

    @Nullable
    @Override
    public Map<String, IDataExtension> decode(@Nullable BsonValue value, ExtraInfo extraInfo)
    {
        if (value == null || !value.isDocument()) return null;
        BsonDocument doc = value.asDocument();

        Map<String, IDataExtension> out = null;
        for (String key : doc.keySet())
        {
            Codec<IDataExtension> codec = DataExtensions.codecForKey(key);
            if (codec == null) continue; // unknown type suffix — ignore

            IDataExtension decoded = codec.decode(doc.get(key), extraInfo);
            if (decoded != null)
            {
                if (out == null) out = new LinkedHashMap<>();
                out.put(key, decoded);
            }
        }
        return out;
    }

    @Override
    public BsonValue encode(@Nullable Map<String, IDataExtension> map, ExtraInfo extraInfo)
    {
        BsonDocument doc = new BsonDocument();
        if (map != null)
        {
            for (Map.Entry<String, IDataExtension> entry : map.entrySet())
            {
                Codec<IDataExtension> codec = DataExtensions.codecForKey(entry.getKey());
                if (codec != null) doc.append(entry.getKey(), codec.encode(entry.getValue(), extraInfo));
            }
        }
        return doc;
    }

    @Nullable
    @Override
    public Map<String, IDataExtension> decodeJson(@Nonnull RawJsonReader reader, ExtraInfo extraInfo) throws IOException
    {
        // Stream-parse like ItemExtensionsCodec: dispatch each key to its type's codec, skip
        // unregistered keys (avoids the deprecated RawJsonReader.readBsonValue default path).
        reader.expect('{');
        reader.consumeWhiteSpace();

        Map<String, IDataExtension> out = null;
        if (!reader.tryConsume('}'))
        {
            while (true)
            {
                String key = reader.readString();
                reader.consumeWhiteSpace();
                reader.expect(':');
                reader.consumeWhiteSpace();

                Codec<IDataExtension> codec = DataExtensions.codecForKey(key);
                if (codec == null)
                {
                    reader.skipValue();
                }
                else
                {
                    extraInfo.pushKey(key, reader);
                    IDataExtension decoded;
                    try
                    {
                        decoded = codec.decodeJson(reader, extraInfo);
                    }
                    finally
                    {
                        extraInfo.popKey();
                    }
                    if (decoded != null)
                    {
                        if (out == null) out = new LinkedHashMap<>();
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
        ObjectSchema schema = new ObjectSchema();
        schema.setAdditionalProperties(true);
        return schema;
    }
}
