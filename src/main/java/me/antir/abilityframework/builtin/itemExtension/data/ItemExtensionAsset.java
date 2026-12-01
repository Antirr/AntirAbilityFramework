package me.antir.abilityframework.builtin.itemExtension.data;

import com.hypixel.hytale.assetstore.AssetExtraInfo;
import com.hypixel.hytale.assetstore.AssetRegistry;
import com.hypixel.hytale.assetstore.AssetStore;
import com.hypixel.hytale.assetstore.codec.AssetBuilderCodec;
import com.hypixel.hytale.assetstore.codec.AssetCodec;
import com.hypixel.hytale.assetstore.map.DefaultAssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * The item-type level extension defaults, authored INLINE inside the item's own JSON under an
 * {@value #EXTENSIONS_KEY} block:
 * <pre>
 * Item/Items/IronSword.json
 * {
 *   ...normal item fields...,
 *   "Extensions": {
 *     "Curse": { "Type": "fire", "Level": 2 },
 *     "Enchantments": [ { "Type": "sharp", "Level": 1 } ]
 *   }
 * }
 * </pre>
 *
 * <p>This asset rides on the engine's {@code Item/Items} folder via {@link ItemExtensionStore}: a
 * second store over the SAME {@code .json} files, decoding only the {@value #EXTENSIONS_KEY} key and
 * ignoring every (engine-owned) item field. The block is decoded by {@link ItemExtensionsCodec} into
 * TYPED {@link IItemExtension} values (or arrays), keyed by the per-extension key ({@code "Curse"},
 * {@code "Enchantments"}…) — the SAME shape an extension takes when written onto an individual
 * stack's metadata, so a stack override and the type default are read with the same {@link KeyedCodec}.
 * Nothing raw is retained: {@link #getOrNull} is a plain typed lookup, no on-demand decode.
 *
 * <p>Reads go through {@link ItemExtensions}, which checks per-stack metadata first and falls back
 * here — mirroring {@code ItemStack#getDisplayName}'s override-then-asset-default resolution.
 *
 * <p>A registered extension may equally be authored as a TOP-LEVEL key of the item's JSON —
 * {@code "Curse": { "Type": "fire" }} beside the engine's own item fields, no block around it — see
 * {@link ItemExtensionAssetCodec}. Both spellings decode into the same map and may be mixed in one
 * file; the block spelling stays the safer one for a key that might one day clash with an engine
 * item field, since only root keys share a namespace with the engine.
 */
public class ItemExtensionAsset implements JsonAssetWithMap<String, DefaultAssetMap<String, ItemExtensionAsset>>
{
    /** The inline key inside an item's JSON that holds the extension block. */
    public static final String EXTENSIONS_KEY = "Extensions";

    public static final AssetCodec<String, ItemExtensionAsset> CODEC;

    private static AssetStore<String, ItemExtensionAsset, DefaultAssetMap<String, ItemExtensionAsset>> ASSET_STORE;

    private String id;
    private AssetExtraInfo.Data assetData;
    /** Extension key ({@code "Curse"}…) → its decoded typed value ({@link IItemExtension} or array). */
    @Nullable
    private Map<String, Object> extensions;

    @Override
    public String getId() {
        return id;
    }

    /**
     * The extension stored under {@code codec}'s key in this item type's inline
     * {@value #EXTENSIONS_KEY} block, or null if the item declares no extensions or none under that
     * key. A typed lookup — the block was decoded to typed objects at load time.
     */
    @Nullable
    public <T> T getOrNull(@Nonnull KeyedCodec<T> codec)
    {
        if (extensions == null) return null;
        @SuppressWarnings("unchecked")
        T value = (T) extensions.get(codec.getKey());
        return value;
    }

    /** Whether this item type declared any inline extensions (diagnostics). */
    public boolean hasData() {
        return extensions != null && !extensions.isEmpty();
    }

    /** The extension keys this item type declared inline ({@code "SAO"}…), empty if none (diagnostics). */
    @Nonnull
    public Set<String> getExtensionKeys() {
        return extensions == null ? java.util.Collections.emptySet() : extensions.keySet();
    }

    // ======================== DECODE SINKS ========================
    /**
     * Records one decoded extension, whichever spelling it was authored in. Called per key by
     * {@link ItemExtensionAssetCodec} for a TOP-LEVEL key, and in bulk by {@link #putExtensions} for
     * the nested {@value #EXTENSIONS_KEY} block.
     */
    void putExtension(@Nonnull String key, @Nonnull Object value)
    {
        if (extensions == null) extensions = new HashMap<>();
        extensions.put(key, value);
    }

    /**
     * Merges the nested {@value #EXTENSIONS_KEY} block in rather than assigning it, because the
     * top-level keys of the same file decode through {@link #putExtension} into the same map and the
     * two are interleaved in file order. A plain setter would silently drop every top-level
     * extension authored above the block.
     */
    private void putExtensions(@Nullable Map<String, Object> block)
    {
        if (block == null || block.isEmpty()) return;
        if (extensions == null) extensions = new HashMap<>(block);
        else extensions.putAll(block);
    }

    public static AssetStore<String, ItemExtensionAsset, DefaultAssetMap<String, ItemExtensionAsset>> getAssetStore()
    {
        if (ASSET_STORE == null)
        {
            ASSET_STORE = AssetRegistry.getAssetStore(ItemExtensionAsset.class);
        }
        return ASSET_STORE;
    }

    /**
     * The item-type extension defaults, or null when this module is not running.
     *
     * <p>Null rather than a throw because the store only exists while the sub-plugin is enabled, and
     * a disabled sub-plugin leaves null statics rather than a missing class — so every reader of an
     * extension would otherwise die on its first lookup instead of simply finding nothing.
     */
    @Nullable
    public static DefaultAssetMap<String, ItemExtensionAsset> getAssetMap()
    {
        AssetStore<String, ItemExtensionAsset, DefaultAssetMap<String, ItemExtensionAsset>> store = getAssetStore();
        return store != null ? (DefaultAssetMap<String, ItemExtensionAsset>) store.getAssetMap() : null;
    }

    static
    {
        // Built into ItemExtensionAssetCodec rather than through Builder#build(), which would hand
        // back a plain AssetBuilderCodec: the subclass is what lets a registered extension also be
        // authored as a TOP-LEVEL key of the item's JSON, not only inside the EXTENSIONS_KEY block.
        CODEC = new ItemExtensionAssetCodec(AssetBuilderCodec.builder(
                ItemExtensionAsset.class, ItemExtensionAsset::new, Codec.STRING, (ext, id) -> ext.id = id, ext -> ext.id, (ext, data) -> ext.assetData = data, ext -> ext.assetData)
                .append(new KeyedCodec<>(EXTENSIONS_KEY, ItemExtensionsCodec.INSTANCE), ItemExtensionAsset::putExtensions, ext -> ext.extensions).add());
    }
}
