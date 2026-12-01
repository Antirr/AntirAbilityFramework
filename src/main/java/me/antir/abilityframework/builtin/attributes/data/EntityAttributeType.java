package me.antir.abilityframework.builtin.attributes.data;

import com.hypixel.hytale.assetstore.AssetExtraInfo;
import com.hypixel.hytale.assetstore.AssetKeyValidator;
import com.hypixel.hytale.assetstore.AssetRegistry;
import com.hypixel.hytale.assetstore.AssetStore;
import com.hypixel.hytale.assetstore.codec.AssetBuilderCodec;
import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.codec.validation.ValidatorCache;
import me.antir.abilityframework.builtin.attributes.data.clamp.IAttributeBound;
import me.antir.abilityframework.builtin.attributes.data.output.IAttributeOutput;
import me.antir.abilityframework.data.DisplayProperties;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * JSON-loaded attribute type definition. Parallel to Hytale's {@code EntityStatType}.
 *
 * <p>Types are stored in an {@link IndexedLookupTableAssetMap} so every definition has a
 * stable integer index. Use {@link #getIndex(String)} to resolve a name to its index, then
 * store that int in a static field (see pattern below) for zero-allocation, O(1) lookups at
 * runtime — analogous to Hytale's {@code DefaultEntityStatTypes}.
 *
 * <pre>{@code
 * public class MyAttributes {
 *     public static int HEALTH;
 *     public static int MANA;
 *
 *     public static void update() {
 *         HEALTH = EntityAttributeType.getIndex("Health");
 *         MANA   = EntityAttributeType.getIndex("Mana");
 *     }
 * }
 * }</pre>
 *
 * <p>Call {@code MyAttributes.update()} once after assets have loaded. From then on
 * {@code MyAttributes.HEALTH} is a plain int with no further map lookups needed.
 *
 * <h3>Outputs</h3>
 * {@code Effects} declare what this attribute propagates when its value changes.
 * Two registered types: {@code "Attribute"}, {@code "Stat"}.
 *
 * <h3>Display</h3>
 * {@code "DisplayProperties": { "Name": ..., "Description": ..., "Icon": ... }} sets what menus show for the
 * attribute (see {@link DisplayProperties}). The older top-level {@code "Description"} still loads and is used
 * when {@code DisplayProperties} has no description.
 */
public class EntityAttributeType implements JsonAssetWithMap<String, IndexedLookupTableAssetMap<String, EntityAttributeType>>
{
    public static final AssetBuilderCodec<String, EntityAttributeType> CODEC;
    public static final ValidatorCache<String> VALIDATOR_CACHE;
    private static AssetStore<String, EntityAttributeType, IndexedLookupTableAssetMap<String, EntityAttributeType>> ASSET_STORE;
    public static final EntityAttributeType UNKNOWN;
    public static final int UNKNOWN_ID = 0;

    protected String id;
    AssetExtraInfo.Data data;
    protected boolean unknown;

    @Nonnull private DisplayProperties display = DisplayProperties.NONE;
    /** Top-level {@code "Description"}, kept for attribute files written before {@code DisplayProperties}. */
    private String legacyDescription = "";
    private double defaultValue = 0.0;
    private boolean shared = false;
    @Nonnull private NumericKind kind = NumericKind.FLOAT;
    @Nullable private IAttributeBound bound = null;
    private IAttributeOutput[] effects = new IAttributeOutput[0];

    // ── Asset store ───────────────────────────────────────────────────────────
    public static AssetStore<String, EntityAttributeType, IndexedLookupTableAssetMap<String, EntityAttributeType>> getAssetStore()
    {
        if (ASSET_STORE == null)
        {
            ASSET_STORE = AssetRegistry.getAssetStore(EntityAttributeType.class);
        }
        return ASSET_STORE;
    }

    public static IndexedLookupTableAssetMap<String, EntityAttributeType> getAssetMap() {
        return getAssetStore().getAssetMap();
    }

    public EntityAttributeType() {}

    public EntityAttributeType(String id, double defaultValue, boolean shared, String description, @Nullable IAttributeBound bound, IAttributeOutput[] effects)
    {
        this.id = id;
        this.defaultValue = defaultValue;
        this.shared = shared;
        this.legacyDescription = description != null ? description : "";
        this.bound = bound;
        this.effects = effects;
    }

    @Nullable
    public static EntityAttributeType get(@Nonnull String id) {
        return getAssetMap().getAsset(id);
    }

    @Nullable
    public static EntityAttributeType get(int index) {
        return getAssetMap().getAsset(index);
    }

    /** Returns the integer index for {@code id}, or {@code -1} if not found. */
    public static int getIndex(@Nonnull String id) {
        return getAssetMap().getIndexOrDefault(id, -1);
    }

    /** Returns the integer index for {@code id}, or {@code defaultValue} if not found. */
    public static int getIndexOrDefault(@Nonnull String id, int defaultValue) {
        return getAssetMap().getIndexOrDefault(id, defaultValue);
    }

    // ── Getters ───────────────────────────────────────────────────────────────
    @Override
    public String getId() {
        return id;
    }

    /** What menus show for this attribute; {@link DisplayProperties#NONE} when none is authored. */
    @Nonnull
    public DisplayProperties getDisplay() {
        return display;
    }

    /** The display name, or the attribute id when none is authored. */
    @Nonnull
    public String getDisplayName() {
        return display.nameOr(id);
    }

    /** The display description, falling back to the legacy top-level {@code "Description"}. */
    @Nonnull
    public String getDescription() {
        return display.descriptionOr(legacyDescription);
    }

    /** The display icon path, or {@code null} when none is authored. */
    @Nullable
    public String getIcon() {
        return display.iconOr(null);
    }

    public double getDefaultValue() {
        return defaultValue;
    }

    /** The storage kind for this attribute's per-entity values ({@link NumericKind#FLOAT} default). */
    @Nonnull
    public NumericKind getKind() {
        return kind;
    }

    /**
     * Creates a fresh per-entity value for this type at {@code index}, backed by this type's
     * {@link #getKind() kind} and initialised to the type default with this type's bound.
     */
    @Nonnull
    public EntityAttributeValue createValue(int index)
    {
        EntityAttributeValue value = kind.create();
        value.init(index, this);
        return value;
    }

    /** When {@code true} changes are also sent to nearby observers (otherUpdates). */
    public boolean isShared() {
        return shared;
    }

    public boolean isUnknown() {
        return this.unknown;
    }

    /** Returns the default bound for this type, or {@code null} if no bounding is configured. */
    @Nullable
    public IAttributeBound getBound() {
        return bound;
    }

    @Nonnull
    public IAttributeOutput[] getOutputs() {
        return effects;
    }

    @Nonnull
    public static EntityAttributeType getUnknownFor(final String unknownId)
    {
        return new EntityAttributeType()
        {
            {
                this.id = unknownId;
                this.unknown = true;
            }
        };
    }

    // ── Codec ─────────────────────────────────────────────────────────────────
    static
    {
        CODEC = AssetBuilderCodec.builder(EntityAttributeType.class, EntityAttributeType::new, Codec.STRING, (statType, s) -> statType.id = s, (statType) -> statType.id, (asset, data) -> asset.data = data, (asset) -> asset.data)
                .append(new KeyedCodec<>("DisplayProperties", DisplayProperties.CODEC), (attribute, value) -> attribute.display = value != null ? value : DisplayProperties.NONE, attribute -> attribute.display).add()
                .append(new KeyedCodec<>("Description", Codec.STRING), (attribute, value) -> attribute.legacyDescription = value != null ? value : "", attribute -> attribute.legacyDescription).add()
                .append(new KeyedCodec<>("DefaultValue", Codec.DOUBLE), (attribute, value) -> attribute.defaultValue = value != null ? value : 0.0, attribute -> attribute.defaultValue).add()
                .append(new KeyedCodec<>("ValueType", NumericKind.CODEC), (attribute, value) -> attribute.kind = value != null ? value : NumericKind.FLOAT, attribute -> attribute.kind).add()
                .append(new KeyedCodec<>("Shared", Codec.BOOLEAN), (attribute, value) -> attribute.shared = value != null && value, attribute -> attribute.shared).add()
                .append(new KeyedCodec<>("Bound", IAttributeBound.CODEC), (attribute, value) -> attribute.bound = value, attribute -> attribute.bound).add()
                .append(new KeyedCodec<>("Effects", new ArrayCodec<>(IAttributeOutput.CODEC, IAttributeOutput[]::new)), (attribute, value) -> attribute.effects = value != null ? value : new IAttributeOutput[0], attribute -> attribute.effects).add()
                .build();
        VALIDATOR_CACHE = new ValidatorCache<>(new AssetKeyValidator(EntityAttributeType::getAssetStore));
        UNKNOWN = getUnknownFor("Unknown");
    }
}
