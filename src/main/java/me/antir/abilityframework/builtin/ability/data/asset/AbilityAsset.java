package me.antir.abilityframework.builtin.ability.data.asset;

import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import me.antir.abilityframework.data.asset.AbilityAssetCodec;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.AbilityModule;

/**
 * One ability file, kept as the raw document the author wrote so plugin verbs need no Java fields and
 * no {@code "Type"} discriminator. Validation happens in the compiler, not the codec.
 *
 * <ul>
 * <li>{@code "Parent": "<id>"}: inherit another ability document ({@link AbilityAssetCodec}, child wins).</li>
 * <li>{@code "Abstract": true}: exists only to be inherited; never compiled or learnable. Not inherited
 *     by children ({@code AbilityAssetCodec.NOT_INHERITED}).</li>
 * <li>Merge rules: an object merges key by key; an array (or scalar) replaces; {@code "Key+"} /
 *     {@code "+Key"} splices the child's list after / before the inherited one. A plain key is applied
 *     before its splice. {@code '+'} is therefore reserved at either end of a key ({@link Bson#merge}).</li>
 * </ul>
 */
public class AbilityAsset extends RawDocumentAsset implements JsonAssetWithMap<String, IndexedLookupTableAssetMap<String, AbilityAsset>>
{
    public static final AbilityAssetCodec<AbilityAsset> MAP_CODEC = new AbilityAssetCodec<>(AbilityAsset::new);

    public static IndexedLookupTableAssetMap<String, AbilityAsset> getAssetMap() {
        return AbilityModule.get().getAbilityAssetMap();
    }

    public int getMaxLevel() {
        return Math.max(1, Bson.i(this.body, "MaxLevel", 1));
    }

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

    /** The UI texture path; defaults to {@code IconPath} plus the asset id. */
    public String getIcon()
    {
        String folder = normalizeFolder(Bson.str(this.body, "IconPath", "Icons/Abilities/"));
        String icon = Bson.str(this.body, "Icon", "");
        if (icon == null || icon.isEmpty()) return folder + this.id + ".png";

        String file = icon.endsWith(".png") ? icon : icon + ".png";
        return file.indexOf('/') >= 0 ? file : folder + file;
    }

    private static String normalizeFolder(String path)
    {
        if (path == null || path.isEmpty()) return "";
        return path.endsWith("/") ? path : path + "/";
    }

    /** Inert replacement installed when an ability file is removed (indexed slots persist). */
    public static AbilityAsset getUnknownFor(String id) {
        return unknown(new AbilityAsset(), id);
    }
}
