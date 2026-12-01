package me.antir.abilityframework.builtin.ability3.data.bundle;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.schema.SchemaContext;
import com.hypixel.hytale.codec.schema.config.ArraySchema;
import com.hypixel.hytale.codec.schema.config.Schema;
import com.hypixel.hytale.codec.util.RawJsonReader;
import org.bson.BsonValue;

import javax.annotation.Nonnull;
import java.io.IOException;

/**
 * Passthrough codec that keeps an authored JSON array as its raw {@link BsonValue}
 * (un-decoded), so a {@link Bundle}'s {@code Actions} can be parameter-substituted before
 * being decoded into concrete actions. Decode/encode are identity.
 */
public final class RawBsonArrayCodec implements Codec<BsonValue>
{
    public static final RawBsonArrayCodec INSTANCE = new RawBsonArrayCodec();

    @Override
    public BsonValue decode(@Nonnull BsonValue bsonValue, ExtraInfo extraInfo) {
        return bsonValue;
    }

    @Override
    public BsonValue encode(BsonValue value, ExtraInfo extraInfo) {
        return value;
    }

    @Override
    public BsonValue decodeJson(@Nonnull RawJsonReader reader, ExtraInfo extraInfo) throws IOException {
        return RawJsonReader.readBsonValue(reader);
    }

    @Nonnull
    @Override
    public Schema toSchema(@Nonnull SchemaContext context) {
        return new ArraySchema();
    }
}
