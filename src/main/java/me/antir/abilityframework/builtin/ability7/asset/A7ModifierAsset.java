package me.antir.abilityframework.builtin.ability7.asset;

import com.hypixel.hytale.assetstore.AssetExtraInfo;
import com.hypixel.hytale.assetstore.AssetRegistry;
import com.hypixel.hytale.assetstore.AssetStore;
import com.hypixel.hytale.assetstore.codec.AssetBuilderCodec;
import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import org.bson.BsonDocument;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * A modifier (D8). Three kinds of change:
 * <ol>
 *     <li><b>Param folds</b> — {@code Params: { "Damage": { "More": "0.1 * Stacks" }, "Radius": { "Add": 1 } }},
 *     folded per instance in order-independent buckets.</li>
 *     <li><b>Block injection</b> — {@code Moves} is a patch merged over the target's moves exactly as a
 *     {@code Parent} would be: add a block to a hook, replace one, delete one with {@code null}, add a stage.
 *     {@code Modes} patches the ability's modes the same way (a toggle or task under a mode).</li>
 *     <li><b>Structure</b> — {@code Labels+}, {@code Swap} (entity id to entity id).</li>
 * </ol>
 * Only param folds see {@code Stacks} and {@code Level}; everything structural is shared across every
 * entity that has the same set of structural modifiers.
 *
 * <pre>
 * { "Targets": { "Labels": ["Technique.Blue"], "Abilities": ["Pull_Orb"], "Moves": ["Cast"] },
 *   "MaxStacks": 5,
 *   "Params": { "Damage": { "More": "0.1 * Stacks" } },
 *   "Moves": { "Cast": { "OnActivate": { "Echo": [ ... ] } } },
 *   "Swap": { "Blue": "Blue_Cursed" } }
 * </pre>
 */
public class A7ModifierAsset implements JsonAssetWithMap<String, IndexedLookupTableAssetMap<String, A7ModifierAsset>>
{
    public static final String PATH = "Ability7/Modifiers";

    @Nonnull
    public static final AssetBuilderCodec<String, A7ModifierAsset> CODEC = AssetBuilderCodec.builder(
            A7ModifierAsset.class, A7ModifierAsset::new, Codec.STRING,
            (a, id) -> a.id = id, a -> a.id, (a, data) -> a.data = data, a -> a.data)
        .<String[]>appendInherited(new KeyedCodec<>("TargetLabels", Codec.STRING_ARRAY), (a, v) -> a.targetLabels = v, a -> a.targetLabels, (a, p) -> a.targetLabels = p.targetLabels)
        .documentation("Abilities carrying any of these labels (or a child label) are reached.").add()
        .<String[]>appendInherited(new KeyedCodec<>("TargetAbilities", Codec.STRING_ARRAY), (a, v) -> a.targetAbilities = v, a -> a.targetAbilities, (a, p) -> a.targetAbilities = p.targetAbilities)
        .documentation("Abilities reached by id.").add()
        .<String[]>appendInherited(new KeyedCodec<>("TargetMoves", Codec.STRING_ARRAY), (a, v) -> a.targetMoves = v, a -> a.targetMoves, (a, p) -> a.targetMoves = p.targetMoves)
        .documentation("Limits param folds to these moves' params. Absent = the ability's own params and every move's.").add()
        .<Integer>appendInherited(new KeyedCodec<>("MaxStacks", Codec.INTEGER), (a, v) -> a.maxStacks = v, a -> a.maxStacks, (a, p) -> a.maxStacks = p.maxStacks).add()
        .<BsonDocument>appendInherited(new KeyedCodec<>("Params", MergeDoc.CODEC), (a, v) -> a.params = v, a -> a.params, (a, p) -> a.params = p.params)
        .documentation("Param -> { Add | Increase | More | Override }; formulas may read Stacks and Level.").add()
        .<BsonDocument>appendInherited(new KeyedCodec<>("Moves", MergeDoc.CODEC), (a, v) -> a.moves = v, a -> a.moves, (a, p) -> a.moves = p.moves)
        .documentation("A patch merged over the target ability's Moves.").add()
        .<BsonDocument>appendInherited(new KeyedCodec<>("Modes", MergeDoc.CODEC), (a, v) -> a.modes = v, a -> a.modes, (a, p) -> a.modes = p.modes)
        .documentation("A patch merged over the target ability's Modes: a new toggle or task under a mode, or a whole mode.").add()
        .<A7Translation>appendInherited(new KeyedCodec<>("TranslationProperties", A7Translation.CODEC), (a, v) -> a.translation = v, a -> a.translation, (a, p) -> a.translation = p.translation)
        .documentation("Name and Description translation keys, as on an item.").add()
        .<String>appendInherited(new KeyedCodec<>("Icon", Codec.STRING), (a, v) -> a.icon = v, a -> a.icon, (a, p) -> a.icon = p.icon).add()
        .<String[]>appendInherited(new KeyedCodec<>("Labels+", Codec.STRING_ARRAY), (a, v) -> a.labelsAdd = v, a -> a.labelsAdd, (a, p) -> a.labelsAdd = p.labelsAdd).add()
        .<BsonDocument>appendInherited(new KeyedCodec<>("Swap", MergeDoc.CODEC), (a, v) -> a.swap = v, a -> a.swap, (a, p) -> a.swap = p.swap)
        .documentation("Entity id -> entity id: which definition a Spawn uses.").add()
        .build();

    private static AssetStore<String, A7ModifierAsset, IndexedLookupTableAssetMap<String, A7ModifierAsset>> ASSET_STORE;

    protected String id;
    protected AssetExtraInfo.Data data;
    protected String[] targetLabels = new String[0];
    protected String[] targetAbilities = new String[0];
    @Nullable
    protected String[] targetMoves;
    protected int maxStacks = 1;
    @Nullable
    protected BsonDocument params, moves, modes, swap;
    @Nullable
    protected A7Translation translation;
    @Nullable
    protected String icon;
    protected String[] labelsAdd = new String[0];
    protected boolean unknown;

    public A7ModifierAsset() {}

    public A7ModifierAsset(String id) {
        this.id = id;
    }

    public static AssetStore<String, A7ModifierAsset, IndexedLookupTableAssetMap<String, A7ModifierAsset>> getAssetStore()
    {
        if (ASSET_STORE == null) ASSET_STORE = AssetRegistry.getAssetStore(A7ModifierAsset.class);
        return ASSET_STORE;
    }

    public static IndexedLookupTableAssetMap<String, A7ModifierAsset> getAssetMap() {
        return getAssetStore().getAssetMap();
    }

    public static A7ModifierAsset getUnknownFor(String id)
    {
        A7ModifierAsset a = new A7ModifierAsset(id);
        a.unknown = true;
        return a;
    }

    @Override
    public String getId() {
        return id;
    }

    public boolean isUnknown() {
        return unknown;
    }

    public String[] targetLabels() {
        return targetLabels != null ? targetLabels : new String[0];
    }

    public String[] targetAbilities() {
        return targetAbilities != null ? targetAbilities : new String[0];
    }

    @Nullable
    public String[] targetMoves() {
        return targetMoves;
    }

    public int maxStacks() {
        return Math.max(1, maxStacks);
    }

    public BsonDocument params() {
        return params != null ? params : new BsonDocument();
    }

    /** True when this modifier changes structure, so it takes part in the shared resolve. */
    public boolean isStructural() {
        return (moves != null && !moves.isEmpty()) || (modes != null && !modes.isEmpty()) || (swap != null && !swap.isEmpty())
            || (labelsAdd != null && labelsAdd.length > 0);
    }

    @Nullable
    public BsonDocument moves() {
        return moves;
    }

    @Nullable
    public BsonDocument modes() {
        return modes;
    }

    public BsonDocument swap() {
        return swap != null ? swap : new BsonDocument();
    }

    public String nameKey() {
        return A7Translation.nameKey(translation, "modifiers", id);
    }

    public String descriptionKey() {
        return A7Translation.descriptionKey(translation, "modifiers", id);
    }

    @Nullable
    public String icon() {
        return icon;
    }

    public String[] labelsAdd() {
        return labelsAdd != null ? labelsAdd : new String[0];
    }
}
