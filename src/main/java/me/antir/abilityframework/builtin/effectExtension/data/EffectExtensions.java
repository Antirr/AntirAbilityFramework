package me.antir.abilityframework.builtin.effectExtension.data;

import com.hypixel.hytale.assetstore.AssetExtraInfo;
import com.hypixel.hytale.assetstore.map.DefaultAssetMap;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Static facade for reading typed {@link IEffectExtension} data off an {@code EntityEffect}
 * definition — the effect-side counterpart of {@code ItemExtensions}.
 *
 * <p><b>Resolution order</b>, per effect id in the {@code Parent} chain: the standalone
 * {@link EffectExtensionOverride} first, then the effect's own inline
 * {@link EffectExtensionAsset#EXTENSIONS_KEY} block. So an override always wins over an inline
 * declaration for the same effect, and both participate in inheritance — an extension authored on
 * {@code Burn_Template} is visible from {@code Burn}.
 *
 * <p><b>Why the chain is walked by hand</b>: {@code EntityEffect} uses {@code appendInherited} for
 * nearly every field, so authors reasonably expect {@code Parent} to work. A sidecar store does not
 * get that for free — it decodes each file in isolation. The walk below reads the parent id straight
 * off our own decoded {@code assetData}, which {@code AssetBuilderCodec} populates from the same
 * file's {@code "Parent"} key, so it needs nothing from the engine's effect class.
 *
 * <p>Register each extension type once at module {@code setup()}, before any asset loads.
 */
public final class EffectExtensions
{
    private EffectExtensions() {}

    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    /** Type → its keyed codec, for the {@link Class}-addressed overloads. */
    private static final Map<Class<?>, KeyedCodec<?>> BY_CLASS = new LinkedHashMap<>();
    /** Extension key → its keyed codec; registration-ordered so iteration is deterministic. */
    private static final Map<String, KeyedCodec<?>> BY_KEY = new LinkedHashMap<>();

    /** Hard cap on the {@code Parent}-chain walk, guarding against cyclic/pathological hierarchies. */
    private static final int MAX_PARENT_DEPTH = 64;

    /**
     * Registers an extension type so it can be resolved by {@link Class} AND decoded from an effect's
     * {@value EffectExtensionAsset#EXTENSIONS_KEY} block (inline or standalone). Call once per type at
     * module {@code setup()}, before any asset loads. For a single-valued extension pass
     * {@code (LimbAffliction.class, LimbAffliction.KEYED_CODEC)}; for a multi-valued one pass the
     * array type {@code (Foo[].class, Foo.KEYED_CODEC)}.
     */
    public static <T> void register(@Nonnull Class<T> type, @Nonnull KeyedCodec<T> codec)
    {
        BY_CLASS.put(type, codec);
        BY_KEY.put(codec.getKey(), codec);
    }

    /** The codec registered for an extension key, or null. Used by {@link EffectExtensionsCodec}. */
    @Nullable
    static KeyedCodec<?> codecForKey(@Nonnull String key)
    {
        return BY_KEY.get(key);
    }

    /** The registered extension keys — for diagnostics. */
    @Nonnull
    public static Set<String> registeredKeys()
    {
        return Collections.unmodifiableSet(new LinkedHashSet<>(BY_KEY.keySet()));
    }

    /** The registered extension types — for diagnostics. */
    @Nonnull
    public static Set<Class<?>> registeredClasses()
    {
        return Collections.unmodifiableSet(new LinkedHashSet<>(BY_CLASS.keySet()));
    }

    /**
     * The extension under {@code codec}'s key for this effect id, walking the {@code Parent} chain and
     * preferring a standalone override over an inline block at each level. Null when nothing in the
     * chain declares it.
     */
    @Nullable
    public static <T> T get(@Nullable String effectId, @Nonnull KeyedCodec<T> codec)
    {
        if (effectId == null || effectId.isEmpty()) return null;

        DefaultAssetMap<String, EffectExtensionOverride> overrides = EffectExtensionOverride.getAssetMap();
        DefaultAssetMap<String, EffectExtensionAsset> inline = EffectExtensionAsset.getAssetMap();

        // Bounded walk: a malformed Parent chain (a cycle, or an effect that is its own parent) must
        // never spin the caller forever — no real effect hierarchy comes anywhere near this deep.
        String current = effectId;
        for (int depth = 0; current != null && depth < MAX_PARENT_DEPTH; depth++)
        {
            EffectExtensionOverride override = overrides != null ? overrides.getAsset(current) : null;
            T fromOverride = readOrNull(override, codec, current);
            if (fromOverride != null) return fromOverride;

            EffectExtensionAsset asset = inline != null ? inline.getAsset(current) : null;
            T fromInline = readOrNull(asset, codec, current);
            if (fromInline != null) return fromInline;

            // The inline sidecar decodes the effect's real file, so its assetData carries the same
            // "Parent" the engine sees. An override file has no parent of its own to follow.
            current = parentOf(asset);
        }
        return null;
    }

    /** As {@link #get(String, KeyedCodec)}, for an effect resolved by its dense asset index. */
    @Nullable
    public static <T> T get(int effectIndex, @Nonnull KeyedCodec<T> codec)
    {
        if (effectIndex == Integer.MIN_VALUE || effectIndex < 0) return null;
        EntityEffect effect = EntityEffect.getAssetMap().getAsset(effectIndex);
        return effect != null ? get(effect.getId(), codec) : null;
    }

    /** As {@link #get(String, KeyedCodec)}, for an effect asset in hand. */
    @Nullable
    public static <T> T get(@Nullable EntityEffect effect, @Nonnull KeyedCodec<T> codec)
    {
        return effect != null ? get(effect.getId(), codec) : null;
    }

    /** As {@link #get(String, KeyedCodec)}, resolving the codec from a {@link #register}ed type. */
    @Nullable
    public static <T> T get(@Nullable String effectId, @Nonnull Class<T> type)
    {
        @SuppressWarnings("unchecked")
        KeyedCodec<T> codec = (KeyedCodec<T>) BY_CLASS.get(type);
        return codec != null ? get(effectId, codec) : null;
    }

    /** As {@link #get(int, KeyedCodec)}, resolving the codec from a {@link #register}ed type. */
    @Nullable
    public static <T> T get(int effectIndex, @Nonnull Class<T> type)
    {
        @SuppressWarnings("unchecked")
        KeyedCodec<T> codec = (KeyedCodec<T>) BY_CLASS.get(type);
        return codec != null ? get(effectIndex, codec) : null;
    }

    /** Whether any effect declares an extension under this type — cheap guard for hot paths. */
    public static boolean isRegistered(@Nonnull Class<?> type)
    {
        return BY_CLASS.containsKey(type);
    }

    /**
     * One level of the walk: a malformed extension block shouldn't break the caller, so a bad decode
     * degrades to "absent" with a warning rather than propagating.
     */
    @Nullable
    private static <T> T readOrNull(@Nullable EffectExtensionData data, @Nonnull KeyedCodec<T> codec, @Nonnull String effectId)
    {
        if (data == null) return null;
        try
        {
            return data.getOrNull(codec);
        }
        catch (RuntimeException e)
        {
            LOGGER.atWarning().log("Ignoring undecodable '%s' extension on effect %s: %s", codec.getKey(), effectId, e.toString());
            return null;
        }
    }

    /** The effect this one inherits from ({@code "Parent"}), or null at the root of the chain. */
    @Nullable
    private static String parentOf(@Nullable EffectExtensionAsset asset)
    {
        if (asset == null) return null;
        AssetExtraInfo.Data data = asset.getAssetData();
        Object parentKey = data != null ? data.getParentKey() : null;
        return parentKey instanceof String parentId ? parentId : null;
    }
}
