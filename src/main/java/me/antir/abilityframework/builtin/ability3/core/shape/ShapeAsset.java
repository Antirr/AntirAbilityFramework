package me.antir.abilityframework.builtin.ability3.core.shape;

import com.hypixel.hytale.assetstore.AssetExtraInfo;
import com.hypixel.hytale.assetstore.codec.AssetCodecMapCodec;
import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;

/**
 * A named, standalone shape (design doc 8.6 level 3): shapes/*.json, referenced by id
 * from any Shape field — edit once, all users update on hot reload.
 *
 * <pre>{ "Type": "Shape", "Shape": { "Type": "DomeShell", "Radius": 6, "Thickness": 1 } }</pre>
 */
public class ShapeAsset implements JsonAssetWithMap<String, IndexedLookupTableAssetMap<String, ShapeAsset>>
{
    public static final BuilderCodec<ShapeAsset> CODEC = BuilderCodec.builder(ShapeAsset.class, ShapeAsset::new)
        .append(new KeyedCodec<>("Shape", AbilityRegistries.SHAPES), (a, v) -> a.shape = v, a -> a.shape).add()
        .build();

    public static final AssetCodecMapCodec<String, ShapeAsset> MAP_CODEC = new AssetCodecMapCodec<>(Codec.STRING,
        (a, v) -> a.id = v, a -> a.id,
        (a, v) -> a.data = v, a -> a.data,
        true);

    private String id;
    private AssetExtraInfo.Data data;
    private Shape shape;

    @Override
    public String getId() {
        return id;
    }

    public Shape shape() {
        return shape;
    }

    /** Links + interns the wrapped shape on first use after (re)load. */
    public synchronized Shape resolvedShape(LinkContext ctx)
    {
        shape.link(ctx);
        // A context-variable shape is a per-execution placeholder — never interned.
        return shape.isContextVariable() ? shape : Shapes.intern(shape);
    }

    /** Inert replacement installed when a shape file is removed (indexed slots persist). */
    public static ShapeAsset getUnknownFor(String id)
    {
        ShapeAsset asset = new ShapeAsset();
        asset.id = id;
        asset.shape = new Shape()
        {
            @Override
            public String key() {
                return "unknown";
            }

            @Override
            public double boundingRadius() {
                return 0.0;
            }

            @Override
            public boolean contains(double dx, double dy, double dz) {
                return false;
            }

            @Override
            public ShapeBlocks blocks() {
                return new ShapeBlocks(new int[0], 0, 0);
            }
        };
        return asset;
    }

    public static ShapeAsset byId(String id)
    {
        IndexedLookupTableAssetMap<String, ShapeAsset> map = AbilitiesModule.getShapeAssetMap();
        return map != null ? map.getAsset(id) : null;
    }

    static
    {
        MAP_CODEC.register("Shape", ShapeAsset.class, CODEC);
    }
}
