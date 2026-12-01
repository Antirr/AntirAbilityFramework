package me.antir.abilityframework.builtin.ability.data.asset;

import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import me.antir.abilityframework.data.asset.AbilityAssetCodec;
import me.antir.abilityframework.builtin.ability.AbilityModule;

/**
 * One reaction file, kept as the document the author wrote.
 *
 * <p>Unlike a marker's reaction (owned by a placed mark), a reaction file belongs to nobody: it
 * declares a condition and applies to everyone who meets it, for as long as they meet it. Nothing
 * grants or revokes it. The file name is the id. Same raw-document codec as {@link AbilityAsset}.
 */
public class ReactionAsset extends RawDocumentAsset implements JsonAssetWithMap<String, IndexedLookupTableAssetMap<String, ReactionAsset>>
{
    public static final AbilityAssetCodec<ReactionAsset> MAP_CODEC = new AbilityAssetCodec<>(ReactionAsset::new);

    public static IndexedLookupTableAssetMap<String, ReactionAsset> getAssetMap() {
        return AbilityModule.get().getReactionAssetMap();
    }

    /** Inert replacement installed when a reaction file is removed (indexed slots persist). */
    public static ReactionAsset getUnknownFor(String id) {
        return unknown(new ReactionAsset(), id);
    }
}
