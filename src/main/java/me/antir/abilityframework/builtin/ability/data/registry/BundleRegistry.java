package me.antir.abilityframework.builtin.ability.data.registry;

import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import me.antir.abilityframework.builtin.ability.data.asset.BundleAsset;

import javax.annotation.Nullable;
import java.util.Collection;

/**
 * The published table of bundles, by id, installed wholesale on load. Only the compiler reads it (a
 * splice leaves nothing behind at runtime); it keeps bundle lookup independent of any asset store.
 */
public final class BundleRegistry
{
    private static volatile Object2ObjectMap<String, BundleAsset> byId = new Object2ObjectOpenHashMap<>();

    private BundleRegistry() {}

    /** Replaces the whole table. Load time only. */
    public static void install(Collection<BundleAsset> bundles)
    {
        Object2ObjectMap<String, BundleAsset> table = new Object2ObjectOpenHashMap<>(bundles.size());
        for (BundleAsset bundle : bundles)
        {
            if (bundle != null && bundle.getId() != null && !bundle.getId().isEmpty())
                table.put(bundle.getId(), bundle);
        }
        byId = table;
    }

    @Nullable
    public static BundleAsset of(@Nullable String id) {
        return id == null || id.isEmpty() ? null : byId.get(id);
    }

    public static int count() {
        return byId.size();
    }
}
