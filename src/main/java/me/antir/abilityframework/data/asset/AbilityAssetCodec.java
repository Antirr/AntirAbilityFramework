package me.antir.abilityframework.data.asset;

import com.hypixel.hytale.assetstore.AssetExtraInfo;
import com.hypixel.hytale.assetstore.codec.AssetCodec;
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
import java.util.Set;
import java.util.function.Supplier;

/**
 * Keeps the whole document instead of projecting it onto fields.
 *
 * <p>Everything an asset store gives a typed codec still applies — pack layering, hot reload,
 * {@code Parent} inheritance — the last of which lands here as a child-wins deep merge
 * ({@link Bson#merge}) rather than as per-field inherit hooks. That merge is also what makes
 * inheritance work for keys the framework has never heard of, which a field-projecting codec can
 * never do.
 *
 * <p>Validation is empty on purpose: an ability document is only meaningful once the compiler has
 * resolved its verbs, so diagnostics are reported there, with the authored path, rather than as
 * codec errors here.
 */
public class AbilityAssetCodec<A extends DocumentAsset> implements AssetCodec<String, A>
{
    @Nonnull
    private final Supplier<A> supplier;
    @Nonnull
    private final KeyedCodec<String> idCodec = new KeyedCodec<>("Id", Codec.STRING);
    @Nonnull
    private final KeyedCodec<String> parentCodec = new KeyedCodec<>("Parent", Codec.STRING);

    /**
     * Keys that describe the FILE rather than what the file describes, and so are never handed down.
     *
     * <p>{@code Abstract} is the one that matters. The merge is otherwise deliberately blind to what a
     * key means — that is what lets inheritance work for vocabulary the framework has never heard of —
     * but a template's marker is a statement about the template, not about the thing deriving from it.
     * Inheriting it makes every child of an {@code "Abstract": true} base abstract too, and the
     * compiler skips abstract assets, so an entire tree of authored abilities loads and then compiles
     * into nothing with no diagnostic anywhere: they were never rejected, they were never READ.
     *
     * <p>{@code Parent} rides along for the same reason and no behavioural one — the pipeline resolves
     * a parent from the authored document through {@link #parentCodec}, never from the merged body —
     * but a grandchild carrying its grandparent's {@code Parent} is a lie anyone reading a dumped body
     * would have to un-learn.
     */
    private static final Set<String> NOT_INHERITED = Set.of("Abstract", "Parent");

    public AbilityAssetCodec(@Nonnull Supplier<A> supplier)
    {
        this.supplier = supplier;
    }

    // ======================== CODEC ========================
    @Override
    public A decode(BsonValue bsonValue, ExtraInfo extraInfo)
    {
        A asset = this.supplier.get();
        if (bsonValue != null && bsonValue.isDocument()) asset.setBody(bsonValue.asDocument());
        return asset;
    }

    @Override
    public BsonValue encode(A asset, ExtraInfo extraInfo) {
        return asset.getBody();
    }

    @Nonnull
    @Override
    public Schema toSchema(@Nonnull SchemaContext context) {
        return new ObjectSchema();
    }

    // ======================== INHERITANCE ========================
    @Override
    public A decodeAndInherit(BsonDocument document, A parent, ExtraInfo extraInfo)
    {
        A asset = this.supplier.get();
        decodeAndInherit(document, asset, parent, extraInfo);
        return asset;
    }

    /**
     * <p>A document with NO parent is merged against an empty one rather than kept as it stands. That
     * costs one copy per asset at load and buys the thing that matters: {@code Bson.SPLICE} keys are
     * resolved on every path, so {@code "Execute+"} in a rooted file and in an orphan file mean the
     * same thing — appending to nothing — instead of the orphan carrying a key spelled with a marker
     * all the way to a compiler that has never heard of it.
     *
     * <p>{@link #NOT_INHERITED} is then taken back off unless this document declared it itself, which
     * is the one place the merge is allowed to know what a key means.
     */
    @Override
    public void decodeAndInherit(BsonDocument document, A asset, @Nullable A parent, ExtraInfo extraInfo)
    {
        BsonDocument body = document != null ? document : new BsonDocument();
        BsonDocument merged = Bson.merge(parent != null ? parent.getBody() : Bson.EMPTY_DOC, body);
        for (String key : NOT_INHERITED)
        {
            if (!body.containsKey(key)) merged.remove(key);
        }
        asset.setBody(merged);
    }

    @Override
    public A decodeAndInheritJson(RawJsonReader reader, A parent, ExtraInfo extraInfo) throws IOException
    {
        A asset = this.supplier.get();
        decodeAndInheritJson(reader, asset, parent, extraInfo);
        return asset;
    }

    @Override
    public void decodeAndInheritJson(RawJsonReader reader, A asset, @Nullable A parent, ExtraInfo extraInfo) throws IOException
    {
        decodeAndInherit(readDocument(reader), asset, parent, extraInfo);
    }

    // ======================== ASSET CODEC ========================
    @Nonnull
    @Override
    public KeyedCodec<String> getKeyCodec() {
        return this.idCodec;
    }

    @Nonnull
    @Override
    public KeyedCodec<String> getParentCodec() {
        return this.parentCodec;
    }

    /**
     * Null, and legally so: the interface declares it {@link Nullable} and every engine caller guards
     * it. See {@link DocumentAsset} for what a document asset gives up by carrying none, which comes
     * to the asset map's tag reverse index and nothing else.
     */
    @Nullable
    @Override
    public AssetExtraInfo.Data getData(A asset) {
        return null;
    }

    @Override
    public A decodeJsonAsset(RawJsonReader reader, AssetExtraInfo<String> extraInfo) throws IOException {
        return decodeAndInheritJsonAsset(reader, null, extraInfo);
    }

    @Override
    public A decodeAndInheritJsonAsset(RawJsonReader reader, @Nullable A parent, AssetExtraInfo<String> extraInfo) throws IOException
    {
        A asset = this.supplier.get();
        decodeAndInherit(readDocument(reader), asset, parent, extraInfo);

        // The id is the file name, as everywhere else in the pipeline — an authored "Id" key is
        // accepted but never authoritative, so a renamed file cannot silently keep the old id.
        String key = extraInfo.getKey();
        asset.setId(key != null ? key : Bson.str(asset.getBody(), "Id", ""));
        return asset;
    }

    // ======================== VALIDATION ========================
    @Override
    public void validate(A asset, ExtraInfo extraInfo) {}

    @Override
    public void validateDefaults(ExtraInfo extraInfo, Set<Codec<?>> tested) {}

    private static BsonDocument readDocument(RawJsonReader reader) throws IOException
    {
        BsonValue value = RawJsonReader.readBsonValue(reader);
        return value != null && value.isDocument() ? value.asDocument() : new BsonDocument();
    }
}
