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
 * Effect extensions authored in a STANDALONE file that augments an effect we don't own, named for the
 * effect it extends:
 * <pre>
 * Server/EffectExtensions/Burn.json
 * {
 *   "Extensions": {
 *     "LimbAffliction": { "Seed": "Parts", "SeedParts": ["L_FOOT", "R_FOOT"], "SpreadMode": "Upward" }
 *   }
 * }
 * </pre>
 *
 * <p>This is the half of the seam that matters for base-game effects. {@code Burn}, {@code Poison}
 * and friends live in the shipped asset pack; authoring into them inline
 * ({@link EffectExtensionAsset}) would require shipping a same-id file that REPLACES the original,
 * duplicating its {@code DamageCalculator}/{@code ApplicationEffects} and silently diverging whenever
 * the base game retunes them. A separate file adds data beside the original and touches nothing.
 *
 * <p>Same {@value EffectExtensionAsset#EXTENSIONS_KEY} wrapper and the same
 * {@link EffectExtensionsCodec} as the inline form, so an extension type is written once and is
 * authorable either way. Unlike the inline store this one owns its files outright, so it needs no
 * {@code logUnusedKeys} suppression — any unrecognised key here is a genuine author error worth
 * warning about.
 *
 * <p>The filename must match an {@code EntityEffect} id; {@link EffectExtensions} logs a warning at
 * lookup time for ids that resolve to no effect.
 */
public class EffectExtensionOverride extends EffectExtensionData
        implements JsonAssetWithMap<String, DefaultAssetMap<String, EffectExtensionOverride>>
{
    /** Asset folder, relative to {@code Server/}. */
    public static final String PATH = "EffectExtensions";

    public static final AssetCodec<String, EffectExtensionOverride> CODEC;

    private static AssetStore<String, EffectExtensionOverride, DefaultAssetMap<String, EffectExtensionOverride>> ASSET_STORE;

    public static AssetStore<String, EffectExtensionOverride, DefaultAssetMap<String, EffectExtensionOverride>> getAssetStore()
    {
        if (ASSET_STORE == null)
        {
            ASSET_STORE = AssetRegistry.getAssetStore(EffectExtensionOverride.class);
        }
        return ASSET_STORE;
    }

    @SuppressWarnings("unchecked")
    public static DefaultAssetMap<String, EffectExtensionOverride> getAssetMap()
    {
        AssetStore<String, EffectExtensionOverride, DefaultAssetMap<String, EffectExtensionOverride>> store = getAssetStore();
        return store != null ? (DefaultAssetMap<String, EffectExtensionOverride>) store.getAssetMap() : null;
    }

    static
    {
        CODEC = AssetBuilderCodec.builder(
                EffectExtensionOverride.class, EffectExtensionOverride::new, Codec.STRING,
                (ext, id) -> ext.id = id, ext -> ext.id, (ext, data) -> ext.assetData = data, ext -> ext.assetData)
                .append(new KeyedCodec<>(EffectExtensionAsset.EXTENSIONS_KEY, EffectExtensionsCodec.INSTANCE),
                        (ext, map) -> ext.extensions = map, ext -> ext.extensions).add()
                .build();
    }
}
