package me.antir.abilityframework.builtin.ability7.asset;

import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.InheritCodec;
import com.hypixel.hytale.codec.schema.SchemaContext;
import com.hypixel.hytale.codec.schema.config.ObjectSchema;
import com.hypixel.hytale.codec.schema.config.Schema;
import com.hypixel.hytale.codec.util.RawJsonReader;
import org.bson.BsonArray;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.util.Map;

/**
 * The merge rule (D7) as a codec: a keyed map merges key by key with its {@code Parent}'s, all the way
 * down. {@code null} deletes a key, {@code "X+": [..]} appends to list {@code X}, any other list or
 * scalar replaces. Modifiers patch ability bodies with the same {@link #merge}.
 *
 * <p>The merged document stays raw until link time, where typed codecs decode it. That is what lets a
 * child, a modifier and a bundle all address a block by name without a splice syntax.
 */
public final class MergeDoc implements InheritCodec<BsonDocument>
{
    public static final MergeDoc CODEC = new MergeDoc(false);
    /**
     * A bundle's {@code Params}: there a top-level {@code null} DECLARES a required text param, so it is kept
     * rather than read as a deletion (which emptied every required param before the linker saw it).
     */
    public static final MergeDoc PARAMS = new MergeDoc(true);

    private final boolean declares;

    private MergeDoc(boolean declares)
    {
        this.declares = declares;
    }

    /** {@link #merge}, keeping a top-level null when this codec declares with it. */
    private BsonDocument mergeTop(@Nullable BsonDocument base, @Nullable BsonDocument patch)
    {
        BsonDocument out = merge(base, patch);
        if (!declares || patch == null) return out;
        for (Map.Entry<String, BsonValue> e : patch.entrySet())
        {
            if (e.getValue().isNull()) out.put(e.getKey(), e.getValue());
        }
        return out;
    }

    /** A new document: {@code base} with {@code patch} merged over it. Neither input is modified. */
    public static BsonDocument merge(@Nullable BsonDocument base, @Nullable BsonDocument patch)
    {
        BsonDocument out = base != null ? base.clone() : new BsonDocument();
        if (patch == null) return out;
        for (Map.Entry<String, BsonValue> e : patch.entrySet())
        {
            String key = e.getKey();
            BsonValue value = e.getValue();
            if (key.endsWith("+") && value.isArray())
            {
                String target = key.substring(0, key.length() - 1);
                BsonArray joined = new BsonArray();
                BsonValue existing = out.get(target);
                if (existing != null && existing.isArray()) joined.addAll(existing.asArray().clone());
                joined.addAll(value.asArray().clone());
                out.put(target, joined);
                continue;
            }
            if (value.isNull())
            {
                out.remove(key);
                continue;
            }
            BsonValue existing = out.get(key);
            if (value.isDocument() && existing != null && existing.isDocument()) out.put(key, merge(existing.asDocument(), value.asDocument()));
            else out.put(key, normalise(copy(value)));
        }
        return out;
    }

    private static BsonValue copy(BsonValue v)
    {
        if (v.isDocument()) return v.asDocument().clone();
        if (v.isArray()) return v.asArray().clone();
        return v;
    }

    /** Folds {@code X+} keys into {@code X} in a document that had nothing to append to. */
    private static BsonValue normalise(BsonValue value) {
        return value.isDocument() ? merge(null, value.asDocument()) : value;
    }

    @Override
    public BsonDocument decode(BsonValue value, ExtraInfo extraInfo) {
        return value == null || value.isNull() ? null : mergeTop(null, value.asDocument());
    }

    @Override
    public BsonValue encode(BsonDocument document, ExtraInfo extraInfo) {
        return document;
    }

    @Override
    public BsonDocument decodeJson(@Nonnull RawJsonReader reader, ExtraInfo extraInfo) throws IOException {
        return decode(RawJsonReader.readBsonValue(reader), extraInfo);
    }

    @Nullable
    @Override
    public BsonDocument decodeAndInherit(BsonDocument document, BsonDocument parent, ExtraInfo extraInfo) {
        return mergeTop(parent, document);
    }

    @Override
    public void decodeAndInherit(BsonDocument document, BsonDocument target, BsonDocument parent, ExtraInfo extraInfo)
    {
        BsonDocument merged = mergeTop(parent, document);
        target.clear();
        target.putAll(merged);
    }

    @Nullable
    @Override
    public BsonDocument decodeAndInheritJson(RawJsonReader reader, BsonDocument parent, ExtraInfo extraInfo) throws IOException
    {
        BsonValue value = RawJsonReader.readBsonValue(reader);
        return mergeTop(parent, value.isDocument() ? value.asDocument() : null);
    }

    @Override
    public void decodeAndInheritJson(RawJsonReader reader, BsonDocument target, BsonDocument parent, ExtraInfo extraInfo) throws IOException
    {
        BsonDocument merged = decodeAndInheritJson(reader, parent, extraInfo);
        target.clear();
        if (merged != null) target.putAll(merged);
    }

    @Nonnull
    @Override
    public Schema toSchema(@Nonnull SchemaContext context) {
        return new ObjectSchema();
    }
}
