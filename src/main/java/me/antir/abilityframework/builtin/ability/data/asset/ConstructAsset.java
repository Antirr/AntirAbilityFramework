package me.antir.abilityframework.builtin.ability.data.asset;

import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import me.antir.abilityframework.data.asset.AbilityAssetCodec;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.AbilityModule;

/**
 * One construct file, kept as the document the author wrote.
 *
 * <pre>
 * // Constructs/Blue_Orb.json
 * {
 *   "Body":   { "Model": "Orb_Blue", "Scale": 1.0, "HitBox": 0.5 },
 *   "Params": { "Radius": 6, "Damage": 30, "Life": 10 },
 *
 *   "Lifetime": "@Life",
 *   "Pulse": 0.25,
 *   "OnOwnerEnd": "Despawn",
 *
 *   "States": {
 *     "Idle":       { "Default": true },
 *     "Controlled": { "OnEnter": [ … ], "OnPulse": [ … ] }
 *   },
 *
 *   "Do":      [ … the moment it exists … ],
 *   "OnPulse": [ … every Pulse, in every state … ],
 *   "OnEnd":   [ { "On": { "Expired": 1.0 }, "Do": [ … ] } ]
 * }
 * </pre>
 *
 * <p>Its own store because any ability, item or NPC can spawn the same construct. The file name is the
 * id. Same raw-document codec and {@code Parent} inheritance as {@link AbilityAsset}.
 */
public class ConstructAsset extends RawDocumentAsset implements JsonAssetWithMap<String, IndexedLookupTableAssetMap<String, ConstructAsset>>
{
    public static final AbilityAssetCodec<ConstructAsset> MAP_CODEC = new AbilityAssetCodec<>(ConstructAsset::new);

    public static IndexedLookupTableAssetMap<String, ConstructAsset> getAssetMap() {
        return AbilityModule.get().getConstructAssetMap();
    }

    /** The level cap its per-level tables are widened to; should match the caster's, which stamps them. */
    public int getMaxLevel() {
        return Math.max(1, Bson.i(this.body, "MaxLevel", 1));
    }

    /** Inert replacement installed when a construct file is removed (indexed slots persist). */
    public static ConstructAsset getUnknownFor(String id) {
        return unknown(new ConstructAsset(), id);
    }
}
