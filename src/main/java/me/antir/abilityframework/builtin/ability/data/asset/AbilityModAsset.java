package me.antir.abilityframework.builtin.ability.data.asset;

import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import me.antir.abilityframework.data.asset.AbilityAssetCodec;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.AbilityModule;

/**
 * One ability mod file: a partial ability document granted per entity by source (like a
 * {@code ValueOverrides} row) that structurally changes that entity's copy of the targeted abilities.
 * The merged result compiles through the ordinary compiler, so a modded cast costs the same as an
 * unmodded one.
 *
 * <ul>
 * <li>{@code "Targets"}: {@code "#*"}, an id, a list of ids, or {@code {Ids, All, Any}}. Always tested
 *     against the unpatched ability, so a patch that retags cannot decide its own eligibility.</li>
 * <li>{@code "Priority"}: merge order, ascending; higher applies last and wins.</li>
 * <li>{@code "Stacking"}: a ceiling or {@code {Max, Numerals, Values}}; absent means max one. Stacks from
 *     all sources add, capped by {@code Max}. See {@code Stacking} for curves and {@code %Token%}s.</li>
 * <li>{@code "Patch"}: merged over each target by {@link Bson#merge}, the same rules as {@code "Parent"}.</li>
 * <li>{@code "Parent"} and {@code "Abstract"} work as for an ability.</li>
 * </ul>
 */
public class AbilityModAsset extends RawDocumentAsset implements JsonAssetWithMap<String, IndexedLookupTableAssetMap<String, AbilityModAsset>>
{
    public static final AbilityAssetCodec<AbilityModAsset> MAP_CODEC = new AbilityAssetCodec<>(AbilityModAsset::new);

    public static IndexedLookupTableAssetMap<String, AbilityModAsset> getAssetMap() {
        return AbilityModule.get().getAbilityModAssetMap();
    }

    /** The id when the file names none. */
    public String getDisplayName()
    {
        String authored = Bson.str(this.body, "DisplayName", "");
        return authored == null || authored.isEmpty() ? this.id : authored;
    }

    public String getDescription()
    {
        String authored = Bson.str(this.body, "Description", "");
        return authored != null ? authored : "";
    }

    /** Inert replacement installed when a mod file is removed (indexed slots persist). */
    public static AbilityModAsset getUnknownFor(String id) {
        return unknown(new AbilityModAsset(), id);
    }
}
