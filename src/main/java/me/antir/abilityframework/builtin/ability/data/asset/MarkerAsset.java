package me.antir.abilityframework.builtin.ability.data.asset;

import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import me.antir.abilityframework.data.asset.AbilityAssetCodec;
import me.antir.abilityframework.builtin.ability.AbilityModule;

/**
 * One marker file, kept as the document the author wrote.
 *
 * <p>Its own store because any ability, item, effect or command can place the same mark. The file
 * name is the id. Same raw-document codec and {@code Parent} inheritance as {@link AbilityAsset}.
 */
public class MarkerAsset extends RawDocumentAsset implements JsonAssetWithMap<String, IndexedLookupTableAssetMap<String, MarkerAsset>>
{
    public static final AbilityAssetCodec<MarkerAsset> MAP_CODEC = new AbilityAssetCodec<>(MarkerAsset::new);

    public static IndexedLookupTableAssetMap<String, MarkerAsset> getAssetMap() {
        return AbilityModule.get().getMarkerAssetMap();
    }

    /** Inert replacement installed when a marker file is removed (indexed slots persist). */
    public static MarkerAsset getUnknownFor(String id) {
        return unknown(new MarkerAsset(), id);
    }
}
