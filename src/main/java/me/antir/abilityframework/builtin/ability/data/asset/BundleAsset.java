package me.antir.abilityframework.builtin.ability.data.asset;

import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import me.antir.abilityframework.data.asset.AbilityAssetCodec;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.data.registry.BundleRegistry;
import org.bson.BsonDocument;

import javax.annotation.Nullable;

/**
 * A reusable run of instructions, written once and SPLICED into whatever uses it.
 *
 * <pre>
 * // Bundles/Cursed_Damage.json
 * {
 *   "Params": { "BaseDamage": 20, "Baseline": 8 },
 *   "Names":  { "Impact": "Magic_Hit" },
 *   "Blocks": { "OnHit": [] },
 *   "Do": [ … , { "ForEach": { "Do": [ "^OnHit" ] } } ]
 * }
 * </pre>
 *
 * <p>Used as a verb starting with {@code #}: {@code "#Chant"} or
 * {@code { "#Cursed_Damage": { "BaseDamage": 26 } }}.
 *
 * <ul>
 * <li>Spliced into the caller at compile, with the caller's numbers bound to the params: no runtime
 *     cost, phases (charge, channel) inside a bundle work, and modifiers scoped to the caller's field
 *     paths still reach the bundle's values.</li>
 * <li>The file name is the id. Bundles load before abilities.</li>
 * </ul>
 */
public class BundleAsset extends RawDocumentAsset implements JsonAssetWithMap<String, IndexedLookupTableAssetMap<String, BundleAsset>>
{
    public static final AbilityAssetCodec<BundleAsset> MAP_CODEC = new AbilityAssetCodec<>(BundleAsset::new);

    public static IndexedLookupTableAssetMap<String, BundleAsset> getAssetMap() {
        return AbilityModule.get().getBundleAssetMap();
    }

    /** Load time only. Reads the published {@link BundleRegistry}, not the asset map. */
    @Nullable
    public static BundleAsset of(@Nullable String id) {
        return BundleRegistry.of(id);
    }

    /**
     * {@code "Params"}: numeric params and defaults (number, per-level table or formula over the
     * bundle's own params), read in the body as {@code @Name}.
     */
    @Nullable
    public BsonDocument params() {
        return Bson.doc(this.body, "Params");
    }

    /** {@code "Names"}: textual params, substituted into instructions before compile. */
    @Nullable
    public BsonDocument names() {
        return Bson.doc(this.body, "Names");
    }

    /**
     * {@code "Blocks"}: action-list params and defaults, run where the body writes {@code ^Name}. Must
     * be declared (an undeclared caller slot is a typo). A caller's list compiles in the caller's param
     * scope ({@code AbilityCompiler.spliceBlock}).
     */
    @Nullable
    public BsonDocument blocks() {
        return Bson.doc(this.body, "Blocks");
    }

    /** {@code "Do"}: the instructions. */
    @Nullable
    public org.bson.BsonValue instructions() {
        return Bson.get(this.body, "Do");
    }

    /** Inert replacement installed when a bundle file is removed (indexed slots persist). */
    public static BundleAsset getUnknownFor(String id) {
        return unknown(new BundleAsset(), id);
    }
}
