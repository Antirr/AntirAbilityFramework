package me.antir.abilityframework.builtin.ability3.data.bundle;

import com.hypixel.hytale.assetstore.AssetExtraInfo;
import com.hypixel.hytale.assetstore.codec.AssetBuilderCodec;
import com.hypixel.hytale.assetstore.codec.AssetCodec;
import com.hypixel.hytale.assetstore.map.DefaultAssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.codecs.BsonDocumentCodec;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * A JSON-authored {@link Bundle}, loaded from {@code Abilities/Bundles/*.json}. Keeps its
 * {@code Actions} as a raw {@link BsonValue} and {@code Params} as a {@link BsonDocument}
 * so a referencing ability can override named params (substituted before decode — see
 * {@link Bundle}). One bundle definition is reused by many abilities via {@code RunBundle}.
 *
 * <pre>{
 *   "Params": { "damage": 8.0, "anim": "SwingRight" },
 *   "Actions": [ { "Type": "PlayAnimation", "Animation": "$anim" },
 *                { "Type": "DealDamage", "Base": "$damage" } ]
 * }</pre>
 */
public class BundleAsset implements JsonAssetWithMap<String, DefaultAssetMap<String, BundleAsset>>
{
    public static final AssetCodec<String, BundleAsset> CODEC = AssetBuilderCodec.builder(
            BundleAsset.class, BundleAsset::new, Codec.STRING,
            (t, id) -> t.id = id, t -> t.id,
            (t, data) -> t.data = data, t -> t.data)
        .append(new KeyedCodec<>("Params", new BsonDocumentCodec()),
            (t, v) -> t.params = v, t -> t.params)
        .documentation("Default named params; a referencing ability overrides any via RunBundle \"Set\".")
        .add()
        .append(new KeyedCodec<>("Actions", RawBsonArrayCodec.INSTANCE),
            (t, v) -> t.actions = v, t -> t.actions)
        .documentation("The action tree, kept raw so \"$name\" placeholders can be substituted before decode.")
        .add()
        .build();

    private String id;
    private AssetExtraInfo.Data data;
    @Nullable private BsonDocument params;
    @Nullable private BsonValue actions;

    @Override
    public String getId() {
        return id;
    }

    /** Builds the runtime {@link Bundle} this asset describes. */
    @Nonnull
    public Bundle toBundle() {
        return new Bundle(id, actions, params);
    }
}
