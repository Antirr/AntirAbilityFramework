package me.antir.abilityframework.data.combat;

import com.hypixel.hytale.assetstore.AssetExtraInfo;
import com.hypixel.hytale.assetstore.AssetKeyValidator;
import com.hypixel.hytale.assetstore.AssetRegistry;
import com.hypixel.hytale.assetstore.AssetStore;
import com.hypixel.hytale.assetstore.codec.AssetBuilderCodec;
import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.validation.ValidatorCache;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageCause;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * HOW a hit was delivered, as opposed to what it is made of.
 *
 * <p>{@link DamageCause} is the second axis and answers a different question. A punch, a sword swing
 * and a thrown rock can all be Physical; a fist and a fire technique can both carry a Physical part.
 * Collapsing the two is what makes "Toughness boosts physical damage" ambiguous: it should raise the
 * punch and leave the technique's physical remainder alone, and a cause alone cannot say so.
 *
 * <p>The split is not symmetric, and that asymmetry is the whole design:
 * <ul>
 *   <li><b>Defence keys on cause.</b> A body absorbs the physical part of a punch, a blade and a
 *       falling rock identically. It does not care what swung.</li>
 *   <li><b>Offence keys on channel.</b> Body strength raises your fists. It has no business raising
 *       the physical fraction of a technique that happens to include one.</li>
 * </ul>
 *
 * <h2>Shaped like DamageCause on purpose</h2>
 * Same {@link JsonAssetWithMap} + {@link IndexedLookupTableAssetMap} pairing, so a channel is a dense
 * int on the hot path rather than a string, and same {@code Inherits} walk, so a grant written against
 * {@code Melee} catches {@code Unarmed} and {@code Weapon} without naming either. That inheritance is
 * the same shape {@link DamageComposition}'s per-cause modifiers already match by, so the fold code that
 * reads it was already written.
 *
 * <p>Unlike a cause, a channel is never authored per hit by hand. It is decided by which path
 * dispatched — a card bundle, an interaction through {@code InteractionDamageHandoff}, a technique through the
 * output economy — which is why it is a field on {@link DamageComposition} rather than optional metadata.
 * A hit always has exactly one, the same way it always has exactly one cause.
 */
public class DamageChannel implements JsonAssetWithMap<String, IndexedLookupTableAssetMap<String, DamageChannel>>
{
    /** What {@link #getIndex} answers for a name no asset claims. Matches {@link DamageComposition#ABSENT}. */
    public static final int ABSENT = Integer.MIN_VALUE;

    /**
     * Hop budget on an {@code Inherits} walk, so a mis-authored cycle cannot hang the damage path.
     * Same budget {@link DamageComposition} gives the cause walk, for the same reason.
     */
    private static final int MAX_DEPTH = 16;

    @Nonnull
    public static final AssetBuilderCodec<String, DamageChannel> CODEC = AssetBuilderCodec.builder(
            DamageChannel.class,
            DamageChannel::new,
            Codec.STRING,
            (channel, id) -> channel.id = id,
            channel -> channel.id,
            (asset, data) -> asset.data = data,
            asset -> asset.data
        )
        .append(new KeyedCodec<>("Inherits", Codec.STRING), (builder, name) -> builder.inherits = name, builder -> builder.inherits)
        .add()
        .append(new KeyedCodec<>("Description", Codec.STRING), (builder, text) -> builder.description = text, builder -> builder.description)
        .add()
        .append(new KeyedCodec<>("DisplayName", Codec.STRING), (builder, text) -> builder.displayName = text, builder -> builder.displayName)
        .add()
        .build();

    @Nonnull
    public static final ValidatorCache<String> VALIDATOR_CACHE = new ValidatorCache<>(new AssetKeyValidator<>(DamageChannel::getAssetStore));

    private static AssetStore<String, DamageChannel, IndexedLookupTableAssetMap<String, DamageChannel>> ASSET_STORE;

    protected AssetExtraInfo.Data data;
    protected String id;
    protected String inherits;
    protected String description = "";
    protected String displayName;

    // ======================== ASSET STORE ========================
    @Nonnull
    public static AssetStore<String, DamageChannel, IndexedLookupTableAssetMap<String, DamageChannel>> getAssetStore()
    {
        if (ASSET_STORE == null)
        {
            ASSET_STORE = AssetRegistry.getAssetStore(DamageChannel.class);
        }
        return ASSET_STORE;
    }

    @Nonnull
    public static IndexedLookupTableAssetMap<String, DamageChannel> getAssetMap() {
        return getAssetStore().getAssetMap();
    }

    public DamageChannel() {}

    public DamageChannel(@Nonnull String id) {
        this.id = id;
    }

    /**
     * Inert replacement installed when a channel file is removed. An indexed lookup table has no
     * holes, so the slot survives the removal and a hit already stamped with it stays readable; the
     * replacement simply inherits nothing, and so matches only itself.
     */
    @Nonnull
    public static DamageChannel getUnknownFor(String id) {
        return new DamageChannel(id != null ? id : "");
    }

    public String getId() {
        return this.id;
    }

    public String getInherits() {
        return this.inherits;
    }

    public String getDescription() {
        return this.description;
    }

    /** What a profile row calls this channel, falling back to the id when nothing is authored. */
    @Nonnull
    public String getDisplayName() {
        return this.displayName != null ? this.displayName : this.id;
    }

    // ======================== LOOKUP ========================
    @Nullable
    public static DamageChannel get(@Nonnull String id) {
        return getAssetMap().getAsset(id);
    }

    @Nullable
    public static DamageChannel get(int index) {
        return index == ABSENT ? null : getAssetMap().getAsset(index);
    }

    /** The dense index for {@code id}, or {@link #ABSENT} when no channel asset claims it. */
    public static int getIndex(@Nullable String id) {
        return id == null ? ABSENT : getAssetMap().getIndexOrDefault(id, ABSENT);
    }

    /** The id behind an index, or null when it names nothing. */
    @Nullable
    public static String idOf(int index)
    {
        DamageChannel channel = get(index);
        return channel != null ? channel.id : null;
    }

    // ======================== INHERITANCE ========================
    /**
     * Whether a hit on {@code channelIndex} should be caught by something written against
     * {@code ancestorIndex} — true when they are the same channel, or when the hit's channel
     * inherits from it however many hops up.
     *
     * <p>{@code ancestorIndex} of {@link #ABSENT} matches everything, which is what makes a
     * contribution or modifier that names no channel apply to every delivery rather than to none.
     * That default is deliberate: "+30% fire damage" is a claim about fire, not about fists, and
     * forcing it to enumerate channels would make the common case the verbose one.
     */
    public static boolean matches(int channelIndex, int ancestorIndex)
    {
        if (ancestorIndex == ABSENT) return true;
        if (channelIndex == ABSENT) return false;
        if (channelIndex == ancestorIndex) return true;

        DamageChannel channel = get(channelIndex);
        for (int depth = 0; channel != null && channel.inherits != null && depth < MAX_DEPTH; depth++)
        {
            int parent = getIndex(channel.inherits);
            if (parent == ancestorIndex) return true;
            if (parent == ABSENT) return false;
            channel = get(parent);
        }
        return false;
    }

    /** {@link #matches(int, int)} by id, for a caller holding authored text rather than an index. */
    public static boolean matches(int channelIndex, @Nullable String ancestorId) {
        return matches(channelIndex, getIndex(ancestorId));
    }

    /** Forces this class to load before any hit is built, mirroring {@link DamageComposition#init()}. */
    public static void init()
    {
    }
}
