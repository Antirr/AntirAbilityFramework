package me.antir.abilityframework.builtin.titles.tag;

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

/**
 * Optional <b>declaration</b> of a {@link Tag}, authored as a JSON asset under {@code Tags/*.json}.
 * Tags work without one (any string interns on first sight via {@link Tag#of}); a declaration just
 * attaches display metadata, and exists to support a future strict typo-guard mode (referencing an
 * undeclared tag becomes a warning). See {@code docs/tag-interning-design.md} §4.
 *
 * <pre>{@code
 * { "DisplayName":"Boss Slayer", "Icon":"Icons/Tags/boss.png" }
 * }</pre>
 *
 * The asset id is the canonical tag name. {@link #declareAll()} interns every declaration into the
 * {@link Tag} table at load time (call it from a {@code LoadedAssetsEvent} hook), so ids/metadata
 * exist before any referencing asset is read.
 */
public class TagDefinition implements JsonAssetWithMap<String, DefaultAssetMap<String, TagDefinition>>
{
    public static final AssetCodec<String, TagDefinition> CODEC;

    private static AssetStore<String, TagDefinition, DefaultAssetMap<String, TagDefinition>> ASSET_STORE;

    private String id;
    AssetExtraInfo.Data data;

    private String displayName = "";
    private String icon = "";

    public static AssetStore<String, TagDefinition, DefaultAssetMap<String, TagDefinition>> getAssetStore()
    {
        if (ASSET_STORE == null)
        {
            ASSET_STORE = AssetRegistry.getAssetStore(TagDefinition.class);
        }
        return ASSET_STORE;
    }

    public static DefaultAssetMap<String, TagDefinition> getAssetMap()
    {
        return (DefaultAssetMap<String, TagDefinition>) getAssetStore().getAssetMap();
    }

    /**
     * Interns every loaded declaration into the {@link Tag} table (metadata). Idempotent; safe to call
     * again after an asset reload. Returns the number of tags declared.
     */
    public static int declareAll()
    {
        int n = 0;
        for (TagDefinition def : getAssetMap().getAssetMap().values())
        {
            def.declare();
            n++;
        }
        return n;
    }

    @Override
    public String getId() { return id; }

    @Nonnull
    public String getDisplayName() { return displayName; }

    @Nonnull
    public String getIcon() { return icon; }

    /** The {@link Tag} this declaration interns/annotates. */
    @Nonnull
    public Tag declare()
    {
        return Tag.declare(id, displayName, icon);
    }

    static
    {
        CODEC = AssetBuilderCodec.builder(
                        TagDefinition.class, TagDefinition::new, Codec.STRING,
                        (t, id) -> t.id = id, t -> t.id,
                        (t, data) -> t.data = data, t -> t.data)
                .append(new KeyedCodec<>("DisplayName", Codec.STRING),
                        (t, value) -> t.displayName = value != null ? value : "", t -> t.displayName).add()
                .append(new KeyedCodec<>("Icon", Codec.STRING),
                        (t, value) -> t.icon = value != null ? value : "", t -> t.icon).add()
                .build();
    }
}
