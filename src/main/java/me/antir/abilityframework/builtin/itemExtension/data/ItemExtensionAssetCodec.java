package me.antir.abilityframework.builtin.itemExtension.data;

import com.hypixel.hytale.assetstore.codec.AssetBuilderCodec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.util.RawJsonReader;

import javax.annotation.Nonnull;
import java.io.IOException;

/**
 * The {@link ItemExtensionAsset} codec, extended so a registered extension can be authored at the
 * TOP LEVEL of an item's JSON rather than only inside the nested
 * {@value ItemExtensionAsset#EXTENSIONS_KEY} block:
 * <pre>
 * Item/Items/IronSword.json
 * {
 *   ...normal item fields...,
 *   "Cursed":       { "Type": "fire", "Level": 2 },
 *   "Enchantments": [ { "Type": "sharp", "Level": 1 } ]
 * }
 * </pre>
 *
 * <p>Both spellings work and compose: the nested block is still decoded by
 * {@link ItemExtensionsCodec} and merged with whatever the root level contributed, so no existing
 * item JSON changes. A key authored in both places resolves to whichever appears LAST in the file.
 *
 * <p><b>How.</b> {@link com.hypixel.hytale.codec.builder.BuilderCodec} dispatches one key at a time
 * through the {@code protected} {@code readEntry}/{@code readAndInheritEntry}, each of which marks
 * the reader, resolves the key against the codec's own fields, and on a miss resets and records it
 * as an unused key. Overriding that pair puts the {@link ItemExtensions} registry in front of the
 * field lookup: a registered key is decoded straight onto the asset, anything else resets and falls
 * through to the engine's own handling unchanged. Asset loads that start from BSON are re-serialised
 * into a {@link RawJsonReader} by {@code AssetStore.decode} before reaching {@code decodeJsonAsset},
 * so the JSON path is the only one there is.
 *
 * <p><b>Why a root key is safe.</b> This store and the engine's {@code Item} store read the same
 * files. The engine's store meets a top-level extension key as an unknown root key, records the NAME
 * and {@code skipValue()}s the whole subtree without parsing it, so an extension's inner field names
 * are free to collide with anything ({@code "MyWeapon": { "Damage": 9 }} never reaches
 * {@code ItemWeapon.CODEC}). Only the root key itself shares a namespace with the engine, and
 * {@link ItemExtensions#register} rejects a key that would collide there.
 */
final class ItemExtensionAssetCodec extends AssetBuilderCodec<String, ItemExtensionAsset>
{
    ItemExtensionAssetCodec(@Nonnull AssetBuilderCodec.Builder<String, ItemExtensionAsset> builder)
    {
        super(builder);
    }

    @Override
    protected void readEntry(@Nonnull RawJsonReader reader, ItemExtensionAsset asset, @Nonnull ExtraInfo extraInfo) throws IOException
    {
        if (readExtensionEntry(reader, asset, extraInfo)) return;
        super.readEntry(reader, asset, extraInfo);
    }

    @Override
    protected void readAndInheritEntry(@Nonnull RawJsonReader reader, ItemExtensionAsset asset, ItemExtensionAsset parent,
                                       @Nonnull ExtraInfo extraInfo) throws IOException
    {
        // No inherit branch of its own: the "Extensions" field isn't an appendInherited one either,
        // so a child item has never inherited its parent's extensions through the codec. Resolution
        // walks the item's Parent chain at READ time instead (ItemExtensions#get), which reaches the
        // engine's Item hierarchy rather than this sidecar store's.
        if (readExtensionEntry(reader, asset, extraInfo)) return;
        super.readAndInheritEntry(reader, asset, parent, extraInfo);
    }

    /**
     * Decodes one top-level key when it names a registered extension, returning whether it consumed
     * the entry. On false the reader is back exactly where it started and the caller delegates to
     * the engine, which re-marks it.
     */
    private static boolean readExtensionEntry(@Nonnull RawJsonReader reader, @Nonnull ItemExtensionAsset asset,
                                              @Nonnull ExtraInfo extraInfo) throws IOException
    {
        reader.mark();
        String key = reader.readString();

        KeyedCodec<?> codec = ItemExtensions.codecForKey(key);
        if (codec == null)
        {
            // reset() also clears the mark, so super's own mark() is legal — RawJsonReader marks
            // don't nest and throw if one is already open.
            reader.reset();
            return false;
        }

        reader.unmark();
        reader.consumeWhiteSpace();
        reader.expect(':');
        reader.consumeWhiteSpace();

        extraInfo.pushKey(key, reader);
        Object decoded;
        try
        {
            decoded = codec.getChildCodec().decodeJson(reader, extraInfo);
        }
        finally
        {
            extraInfo.popKey();
        }

        if (decoded != null) asset.putExtension(key, decoded);
        return true;
    }
}
