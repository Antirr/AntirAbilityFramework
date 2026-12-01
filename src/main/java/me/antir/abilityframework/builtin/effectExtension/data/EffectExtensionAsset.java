package me.antir.abilityframework.builtin.effectExtension.data;

import com.hypixel.hytale.assetstore.AssetRegistry;
import com.hypixel.hytale.assetstore.AssetStore;
import com.hypixel.hytale.assetstore.codec.AssetBuilderCodec;
import com.hypixel.hytale.assetstore.codec.AssetCodec;
import com.hypixel.hytale.assetstore.map.DefaultAssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;

/**
 * Effect extensions authored INLINE inside an effect's own JSON under an {@value #EXTENSIONS_KEY}
 * block — for effects this plugin (or a content plugin) owns:
 * <pre>
 * Server/Entity/Effects/Affliction/Transfigurement.json
 * {
 *   "Duration": 3,
 *   "Debuff": true,
 *   "Extensions": {
 *     "Transfigurement": { "ReactionWindowSeconds": 1.5 }
 *   }
 * }
 * </pre>
 *
 * <p>This asset rides the engine's {@code Entity/Effects} folder via {@code ItemExtensionStore}: a
 * second store over the SAME {@code .json} files, decoding only the {@value #EXTENSIONS_KEY} key and
 * ignoring every (engine-owned) effect field. Registering two stores on one folder is an
 * engine-supported pattern — the engine's own {@code ParticleSpawner}/{@code ParticleSystem} share
 * the {@code Particles} folder.
 *
 * <p>For effects this plugin does NOT own — {@code Burn}, {@code Poison} and the rest of the base
 * game's {@code Status/} set — inline authoring would mean shipping a same-id file that REPLACES the
 * original, duplicating its {@code DamageCalculator} and diverging whenever the base game retunes it.
 * Those are extended through {@link EffectExtensionOverride} instead, which leaves the base file
 * untouched. Reads go through {@link EffectExtensions}, which checks the override first.
 */
public class EffectExtensionAsset extends EffectExtensionData
        implements JsonAssetWithMap<String, DefaultAssetMap<String, EffectExtensionAsset>>
{
    /** The inline key inside an effect's JSON that holds the extension block. */
    public static final String EXTENSIONS_KEY = "Extensions";

    public static final AssetCodec<String, EffectExtensionAsset> CODEC;

    private static AssetStore<String, EffectExtensionAsset, DefaultAssetMap<String, EffectExtensionAsset>> ASSET_STORE;

    public static AssetStore<String, EffectExtensionAsset, DefaultAssetMap<String, EffectExtensionAsset>> getAssetStore()
    {
        if (ASSET_STORE == null)
        {
            ASSET_STORE = AssetRegistry.getAssetStore(EffectExtensionAsset.class);
        }
        return ASSET_STORE;
    }

    @SuppressWarnings("unchecked")
    public static DefaultAssetMap<String, EffectExtensionAsset> getAssetMap()
    {
        AssetStore<String, EffectExtensionAsset, DefaultAssetMap<String, EffectExtensionAsset>> store = getAssetStore();
        return store != null ? (DefaultAssetMap<String, EffectExtensionAsset>) store.getAssetMap() : null;
    }

    static
    {
        CODEC = AssetBuilderCodec.builder(
                EffectExtensionAsset.class, EffectExtensionAsset::new, Codec.STRING,
                (ext, id) -> ext.id = id, ext -> ext.id, (ext, data) -> ext.assetData = data, ext -> ext.assetData)
                .append(new KeyedCodec<>(EXTENSIONS_KEY, EffectExtensionsCodec.INSTANCE),
                        (ext, map) -> ext.extensions = map, ext -> ext.extensions).add()
                .build();
    }
}
