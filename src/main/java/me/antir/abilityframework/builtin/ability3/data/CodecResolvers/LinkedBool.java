package me.antir.abilityframework.builtin.ability3.data.CodecResolvers;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.schema.SchemaContext;
import com.hypixel.hytale.codec.schema.config.Schema;
import com.hypixel.hytale.codec.util.RawJsonReader;
import me.antir.abilityframework.builtin.ability3.data.link.LinkResolve;
import org.bson.BsonBoolean;
import org.bson.BsonValue;

import java.io.IOException;

/**
 * A boolean action field authored as a JSON boolean OR a STRING — a literal
 * {@code "true"}/{@code "false"} or a {@code "@Name"} reference into the ability's
 * {@code Params} (a JSON boolean Param is stored as text, see {@link ParamValue}). Actions
 * decode at LINK time, so the field holds a plain {@code boolean} — no wrapper type.
 */
public final class LinkedBool
{
    public static final Codec<Boolean> CODEC = new LinkedBoolCodec();

    private LinkedBool() {}

    private static final class LinkedBoolCodec implements Codec<Boolean>
    {
        @Override
        public Boolean decode(BsonValue bsonValue, ExtraInfo extraInfo)
        {
            if (bsonValue.isBoolean()) return bsonValue.asBoolean().getValue();
            return Boolean.parseBoolean(LinkResolve.resolveString(bsonValue.asString().getValue()));
        }

        @Override
        public BsonValue encode(Boolean value, ExtraInfo extraInfo) {
            return BsonBoolean.valueOf(Boolean.TRUE.equals(value));
        }

        @Override
        public Boolean decodeJson(RawJsonReader reader, ExtraInfo extraInfo) throws IOException
        {
            reader.consumeWhiteSpace();
            if (reader.peek() == '"') return Boolean.parseBoolean(LinkResolve.resolveString(Codec.STRING.decodeJson(reader, extraInfo)));
            return Codec.BOOLEAN.decodeJson(reader, extraInfo);
        }

        @Override
        public Schema toSchema(SchemaContext context) {
            return Codec.BOOLEAN.toSchema(context);
        }
    }
}
