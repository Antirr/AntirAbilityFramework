package me.antir.abilityframework.builtin.ability7.asset;

import com.hypixel.hytale.assetstore.AssetExtraInfo;
import com.hypixel.hytale.assetstore.AssetRegistry;
import com.hypixel.hytale.assetstore.AssetStore;
import com.hypixel.hytale.assetstore.codec.AssetBuilderCodec;
import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import me.antir.abilityframework.builtin.ability3.data.bundle.RawBsonArrayCodec;
import org.bson.BsonArray;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * A reusable run of ops with typed params, called exactly like an op: the bundle name is the key and
 * its params are the fields. Inlined at link time, so constants fold through.
 *
 * <pre>
 * // Bundle asset Burst
 * { "Params": { "Radius": 3, "Amount": 10, "Cause": "Physical" },
 *   "Run": [ { "Select": { "Sphere": "Radius", "Filter": "Hostile" } },
 *            { "Damage": { "Amount": "Amount", "Cause": "Cause" } } ] }
 *
 * // use site
 * { "Burst": { "Radius": "4 + Level", "Cause": "Fire" } }
 * </pre>
 *
 * A param whose default is a number or a formula is a number param. Any other string default makes it a
 * text param (a damage cause, an entity id, a sound), substituted wherever an op field's string equals
 * the param's name.
 */
public class A7BundleAsset implements JsonAssetWithMap<String, IndexedLookupTableAssetMap<String, A7BundleAsset>>
{
    public static final String PATH = "Ability7/Bundles";

    @Nonnull
    public static final AssetBuilderCodec<String, A7BundleAsset> CODEC = AssetBuilderCodec.builder(
            A7BundleAsset.class, A7BundleAsset::new, Codec.STRING,
            (a, id) -> a.id = id, a -> a.id, (a, data) -> a.data = data, a -> a.data)
        .<BsonDocument>appendInherited(new KeyedCodec<>("Params", MergeDoc.PARAMS), (a, v) -> a.params = v, a -> a.params, (a, p) -> a.params = p.params).add()
        .<BsonValue>appendInherited(new KeyedCodec<>("Run", RawBsonArrayCodec.INSTANCE), (a, v) -> a.ops = v, a -> a.ops, (a, p) -> a.ops = p.ops).add()
        .build();

    private static AssetStore<String, A7BundleAsset, IndexedLookupTableAssetMap<String, A7BundleAsset>> ASSET_STORE;

    protected String id;
    protected AssetExtraInfo.Data data;
    @Nullable
    protected BsonDocument params;
    @Nullable
    protected BsonValue ops;
    protected boolean unknown;

    public A7BundleAsset() {}

    public A7BundleAsset(String id) {
        this.id = id;
    }

    public static AssetStore<String, A7BundleAsset, IndexedLookupTableAssetMap<String, A7BundleAsset>> getAssetStore()
    {
        if (ASSET_STORE == null) ASSET_STORE = AssetRegistry.getAssetStore(A7BundleAsset.class);
        return ASSET_STORE;
    }

    public static IndexedLookupTableAssetMap<String, A7BundleAsset> getAssetMap() {
        return getAssetStore().getAssetMap();
    }

    public static A7BundleAsset getUnknownFor(String id)
    {
        A7BundleAsset a = new A7BundleAsset(id);
        a.unknown = true;
        return a;
    }

    @Override
    public String getId() {
        return id;
    }

    public boolean isUnknown() {
        return unknown;
    }

    public BsonDocument params() {
        return params != null ? params : new BsonDocument();
    }

    public BsonArray run() {
        return ops != null && ops.isArray() ? ops.asArray() : new BsonArray();
    }
}
