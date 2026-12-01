package me.antir.abilityframework.builtin.ability3.data.CodecResolvers;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.schema.SchemaContext;
import com.hypixel.hytale.codec.schema.config.Schema;
import com.hypixel.hytale.codec.util.RawJsonReader;
import me.antir.abilityframework.builtin.ability3.core.registry.NamedRegistry;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.link.LinkResolve;
import org.bson.BsonString;
import org.bson.BsonValue;

import java.io.IOException;

/**
 * A named-strategy action field authored as a STRING — a literal registered name
 * ({@code "ReplaceOldest"}) or a {@code "@Name"} reference into the ability's {@code Params}.
 * The twin of {@link LinkedEnum} over an open {@link NamedRegistry}: content plugins register
 * strategies and abilities pick them up by name (verbatim, case-sensitive). Actions decode at
 * LINK time, so the field holds the resolved instance directly — no wrapper type.
 */
public final class LinkedStrategy
{
    private LinkedStrategy() {}

    /** A codec decoding straight to the registered instance; an unknown name reports a link error and yields the default. */
    public static <T> Codec<T> codec(NamedRegistry<T> registry, String defaultName)
    {
        return new LinkedStrategyCodec<>(registry, defaultName);
    }

    private static final class LinkedStrategyCodec<T> implements Codec<T>
    {
        private final NamedRegistry<T> registry;
        private final String defaultName;

        LinkedStrategyCodec(NamedRegistry<T> registry, String defaultName)
        {
            this.registry = registry;
            this.defaultName = defaultName;
        }

        private T resolve(String raw)
        {
            String s = LinkResolve.resolveString(raw);
            String name = s == null || s.isEmpty() ? defaultName : s;
            T impl = registry.get(name);
            if (impl != null) return impl;
            LinkContext ctx = LinkResolve.context();
            if (ctx == null) throw new IllegalArgumentException("unknown " + registry.kind() + " '" + name + "'");
            ctx.error("unknown " + registry.kind() + " '" + name + "'");
            return registry.get(defaultName);
        }

        @Override
        public T decode(BsonValue bsonValue, ExtraInfo extraInfo) {
            return resolve(bsonValue.asString().getValue());
        }

        @Override
        public BsonValue encode(T value, ExtraInfo extraInfo)
        {
            String name = registry.nameOf(value);
            return new BsonString(name != null ? name : defaultName);
        }

        @Override
        public T decodeJson(RawJsonReader reader, ExtraInfo extraInfo) throws IOException {
            return resolve(Codec.STRING.decodeJson(reader, extraInfo));
        }

        @Override
        public Schema toSchema(SchemaContext context) {
            return Codec.STRING.toSchema(context);
        }
    }
}
