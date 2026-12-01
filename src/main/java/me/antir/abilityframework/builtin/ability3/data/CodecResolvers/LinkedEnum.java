package me.antir.abilityframework.builtin.ability3.data.CodecResolvers;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.schema.SchemaContext;
import com.hypixel.hytale.codec.schema.config.Schema;
import com.hypixel.hytale.codec.util.RawJsonReader;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.link.LinkResolve;
import org.bson.BsonString;
import org.bson.BsonValue;

import java.io.IOException;

/**
 * An enum-valued action field authored as a STRING — a literal constant name
 * ({@code "ReplaceOldest"}) or a {@code "@Name"} reference into the ability's {@code Params}.
 * Because actions decode at LINK time (ActionList materialization), the reference resolves
 * right here and the field holds the plain enum constant — no wrapper type. Constant names
 * match the Java enum verbatim (case-sensitive).
 */
public final class LinkedEnum
{
    private LinkedEnum() {}

    /** A codec decoding straight to {@code E}; a bad name reports a link error and yields {@code fallback}. */
    public static <E extends Enum<E>> Codec<E> codec(Class<E> type, E fallback)
    {
        return new LinkedEnumCodec<>(type, fallback);
    }

    private static final class LinkedEnumCodec<E extends Enum<E>> implements Codec<E>
    {
        private final Class<E> type;
        private final E fallback;

        LinkedEnumCodec(Class<E> type, E fallback)
        {
            this.type = type;
            this.fallback = fallback;
        }

        private E resolve(String raw)
        {
            String s = LinkResolve.resolveString(raw);
            if (s == null || s.isEmpty()) return fallback;
            try
            {
                return Enum.valueOf(type, s);
            }
            catch (IllegalArgumentException e)
            {
                LinkContext ctx = LinkResolve.context();
                if (ctx == null) throw new IllegalArgumentException("unknown " + type.getSimpleName() + " '" + s + "'");
                ctx.error("unknown " + type.getSimpleName() + " '" + s + "'");
                return fallback;
            }
        }

        @Override
        public E decode(BsonValue bsonValue, ExtraInfo extraInfo) {
            return resolve(bsonValue.asString().getValue());
        }

        @Override
        public BsonValue encode(E value, ExtraInfo extraInfo) {
            return new BsonString((value != null ? value : fallback).name());
        }

        @Override
        public E decodeJson(RawJsonReader reader, ExtraInfo extraInfo) throws IOException {
            return resolve(Codec.STRING.decodeJson(reader, extraInfo));
        }

        @Override
        public Schema toSchema(SchemaContext context) {
            return Codec.STRING.toSchema(context);
        }
    }
}
