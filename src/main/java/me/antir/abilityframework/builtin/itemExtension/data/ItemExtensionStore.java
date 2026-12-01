package me.antir.abilityframework.builtin.itemExtension.data;

import com.hypixel.hytale.assetstore.AssetExtraInfo;
import com.hypixel.hytale.assetstore.AssetMap;
import com.hypixel.hytale.assetstore.map.JsonAssetWithMap;
import com.hypixel.hytale.server.core.asset.HytaleAssetStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.nio.file.Path;

/**
 * A {@link HytaleAssetStore} that rides on the engine's {@code Item/Items} folder — it decodes the
 * SAME {@code .json} files as the engine's {@code Item} store but understands only the
 * {@value ItemExtensionAsset#EXTENSIONS_KEY} block. Because it intentionally reads files it only
 * partially understands, every other (engine-owned) item field would be reported as an "unused
 * key"; this store silences that per-asset warning so item files don't spam the log once per field.
 *
 * <p>The engine's own {@code Item} store still emits a single {@code "Unused key: Extensions"} per
 * extended item (its codec doesn't know our block) — that belongs to a store we don't own and is
 * left as-is. Registering two stores on one folder is an engine-supported pattern (the engine's
 * own {@code ParticleSpawner}/{@code ParticleSystem} share the {@code Particles} folder).
 */
public class ItemExtensionStore<K, T extends JsonAssetWithMap<K, M>, M extends AssetMap<K, T>> extends HytaleAssetStore<K, T, M>
{
    public ItemExtensionStore(@Nonnull HytaleAssetStore.Builder<K, T, M> builder)
    {
        super(builder);
    }

    @Override
    public void logUnusedKeys(@Nonnull K key, @Nullable Path assetPath, @Nonnull AssetExtraInfo<K> extraInfo)
    {
        // No-op: this store deliberately decodes full item files and reads only the
        // "Extensions" block, so every other item key is "unused" by design.
    }
}
