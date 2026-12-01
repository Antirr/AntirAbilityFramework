package me.antir.abilityframework.builtin.ability3.data.data;

import com.hypixel.hytale.assetstore.AssetRegistry;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;

/**
 * The one interner for {@link AbilityData} keys. A data key is authored as a verbatim spelling
 * ("BlueAttuned", "combat=lastHit") and interned to the engine's global tag index
 * ({@link AssetRegistry#getOrCreateTagIndex}) so the store keys on a dense {@code int} — no string
 * hashing on the hot path, and every framework site that spells the same key agrees on one index.
 *
 * <p>The engine table is one-way (spelling → index) and its indices are <b>per-process</b> (assigned
 * in intern order), so the store cannot be persisted by index. We therefore keep the missing half —
 * a {@code index → spelling} reverse table — populated on every {@link #intern}. Any value that
 * reaches the store did so through a key that was interned here (an action resolving its key at link,
 * or the codec interning a loaded spelling), so {@link #spelling} can always recover the name the
 * store encodes with. Interning happens at link/decode time only, never on the cast hot path, so the
 * synchronized reverse map costs nothing that matters.
 */
public final class DataKeys
{
    private static final Int2ObjectMap<String> REVERSE = Int2ObjectMaps.synchronize(new Int2ObjectOpenHashMap<>());

    private DataKeys() {}

    /** Interns a key spelling to its stable per-process index, recording the reverse mapping. */
    public static int intern(String spelling)
    {
        int index = AssetRegistry.getOrCreateTagIndex(spelling);
        REVERSE.put(index, spelling);
        return index;
    }

    /** The spelling an index was interned from, or {@code null} if this process never interned it. */
    public static String spelling(int index)
    {
        return REVERSE.get(index);
    }
}
