package me.antir.abilityframework.builtin.effectExtension.data;

import com.hypixel.hytale.assetstore.AssetExtraInfo;
import com.hypixel.hytale.codec.KeyedCodec;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collections;
import java.util.Map;
import java.util.Set;

/**
 * Shared body of the two effect-extension asset shapes — the inline
 * {@link EffectExtensionAsset} (a block inside an {@code Entity/Effects} JSON) and the standalone
 * {@link EffectExtensionOverride} (its own file under {@code EffectExtensions/}). Both hold the same
 * thing: an effect id and its decoded, typed extension map.
 *
 * <p>Two classes exist rather than one because {@code AssetRegistry} keys stores by asset class, so
 * two stores over two folders need two types; everything below that distinction lives here.
 */
public abstract class EffectExtensionData
{
    /** Effect id this data belongs to — the asset filename, matching an {@code EntityEffect} id. */
    protected String id;
    protected AssetExtraInfo.Data assetData;
    /** Extension key ({@code "LimbAffliction"}…) → its decoded typed value ({@link IEffectExtension} or array). */
    @Nullable
    protected Map<String, Object> extensions;

    public String getId() {
        return id;
    }

    public AssetExtraInfo.Data getAssetData() {
        return assetData;
    }

    /**
     * The extension stored under {@code codec}'s key, or null if this asset declares no extensions or
     * none under that key. A typed lookup — the block was decoded to typed objects at load time.
     */
    @Nullable
    public <T> T getOrNull(@Nonnull KeyedCodec<T> codec)
    {
        if (extensions == null) return null;
        @SuppressWarnings("unchecked")
        T value = (T) extensions.get(codec.getKey());
        return value;
    }

    /** Whether this asset declared any extensions (diagnostics). */
    public boolean hasData() {
        return extensions != null && !extensions.isEmpty();
    }

    /** The extension keys this asset declared, empty if none (diagnostics). */
    @Nonnull
    public Set<String> getExtensionKeys() {
        return extensions == null ? Collections.emptySet() : extensions.keySet();
    }
}
