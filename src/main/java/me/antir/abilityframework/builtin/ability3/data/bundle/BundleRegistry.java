package me.antir.abilityframework.builtin.ability3.data.bundle;

import com.hypixel.hytale.logger.HytaleLogger;

import javax.annotation.Nullable;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * The runtime registry of loaded {@link Bundle}s, keyed by id. {@link RunBundleAction}
 * resolves bundles through here at link time. Populated by the bundle asset
 * {@code LoadedAssetsEvent}; abilities are recompiled afterward so any {@code RunBundle}
 * references pick up the (re)loaded bundles regardless of asset load order.
 */
public final class BundleRegistry
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    private static final Map<String, Bundle> BUNDLES = new ConcurrentHashMap<>();

    private BundleRegistry() {}

    public static void register(Bundle bundle)
    {
        if (bundle == null || bundle.id() == null || bundle.id().isEmpty()) return;
        BUNDLES.put(bundle.id(), bundle);
    }

    @Nullable
    public static Bundle get(String id) {
        return id == null ? null : BUNDLES.get(id);
    }

    /**
     * Merges a freshly-loaded asset batch (additive by id, like the ability definition table —
     * {@code LoadedAssetsEvent} can fire once per pack, so this must not clear prior batches).
     * A reloaded bundle overwrites its previous entry.
     */
    public static void registerAll(Iterable<Bundle> bundles)
    {
        int count = 0;
        for (Bundle bundle : bundles)
        {
            register(bundle);
            count++;
        }
        LOGGER.at(Level.INFO).log("registered %d action bundle(s)", count);
    }
}
