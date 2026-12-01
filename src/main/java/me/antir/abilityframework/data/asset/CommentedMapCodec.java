package me.antir.abilityframework.data.asset;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import com.hypixel.hytale.codec.exception.CodecException;
import com.hypixel.hytale.codec.util.RawJsonReader;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.util.Collections;
import java.util.Map;
import java.util.function.Supplier;

/**
 * A {@link MapCodec} that treats a {@code $}-prefixed key as an author's note and skips it.
 *
 * <h2>Why this exists</h2>
 * An engine {@code BuilderCodec} decodes an object against a fixed set of known fields, so a key it
 * has never heard of — {@code "$Comment"} — is simply skipped, which is what makes every asset in
 * this framework readable: the note sits next to the thing it explains. A {@code MapCodec} has no
 * such set. Every key in the object IS data, so {@code "$Note": "..."} is handed to the VALUE codec,
 * and a map of numbers dies with {@code Unexpected string: "...", expected NaN, Infinity, -Infinity}
 * — a message that names the note's text and never the fact that the key was the problem.
 *
 * <p>Gen-5 put three maps in front of authors — an ability's {@code Moves}, a move's {@code Params},
 * a modifier's {@code Params} — and those are exactly the places a number wants a sentence beside it.
 * So the comment convention holds everywhere in a gen-5 asset rather than everywhere except the
 * three spots that matter, and the whole cost is skipping a key.
 *
 * <p>The BSON path drops them too. Nothing writes a {@code $} key into BSON, but a round-trip
 * through a document should not resurrect one as data.
 */
public final class CommentedMapCodec<V, M extends Map<String, V>> extends MapCodec<V, M>
{
    private final Codec<V> valueCodec;
    private final Supplier<M> supplier;

    public CommentedMapCodec(Codec<V> valueCodec, Supplier<M> supplier)
    {
        super(valueCodec, supplier);
        this.valueCodec = valueCodec;
        this.supplier = supplier;
    }

    /** True for a key the author meant as prose rather than data. */
    public static boolean isComment(String key) {
        return key != null && !key.isEmpty() && key.charAt(0) == '$';
    }

    @Override
    public Map<String, V> decodeJson(@Nonnull RawJsonReader reader, @Nonnull ExtraInfo extraInfo) throws IOException
    {
        reader.expect('{');
        reader.consumeWhiteSpace();
        if (reader.tryConsume('}')) return Collections.emptyMap();

        M map = this.supplier.get();
        while (true)
        {
            String key = reader.readString();
            reader.consumeWhiteSpace();
            reader.expect(':');
            reader.consumeWhiteSpace();
            extraInfo.pushKey(key, reader);
            try
            {
                if (isComment(key)) reader.skipValue();
                else map.put(key, this.valueCodec.decodeJson(reader, extraInfo));
            }
            catch (Exception e)
            {
                throw new CodecException("Failed to decode", reader, extraInfo, e);
            }
            finally
            {
                extraInfo.popKey();
            }

            reader.consumeWhiteSpace();
            if (reader.tryConsumeOrExpect('}', ',')) return Collections.unmodifiableMap(map);
            reader.consumeWhiteSpace();
        }
    }

    @Override
    public Map<String, V> decode(@Nonnull BsonValue bsonValue, @Nonnull ExtraInfo extraInfo)
    {
        BsonDocument document = bsonValue.asDocument();
        if (document.isEmpty()) return Collections.emptyMap();

        M map = this.supplier.get();
        for (Map.Entry<String, BsonValue> entry : document.entrySet())
        {
            if (isComment(entry.getKey())) continue;
            map.put(entry.getKey(), this.valueCodec.decode(entry.getValue(), extraInfo));
        }
        return Collections.unmodifiableMap(map);
    }
}
