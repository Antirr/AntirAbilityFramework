package me.antir.abilityframework.builtin.ability3.core.runner;

import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;

import java.util.ArrayList;

/**
 * The open lane registry (moves-runners-dispatch design 5): a lane is a named concurrency
 * track for runners on one entity, interned VERBATIM (case-sensitive, R18) to a small int.
 * Interning happens at link time only; the press/tick paths deal exclusively in ints.
 *
 * <p>Priority BANDS gate interruption (design 5.1.6): a band-200 swing cannot stop a
 * band-800 grip. Bands are plain ints so content can slot between the named tiers.
 */
public final class Lanes
{
    /** "occupies no lane" — one-shots and holder runners. */
    public static final int NONE = -1;

    private static final Object2IntOpenHashMap<String> IDS = new Object2IntOpenHashMap<>();
    private static final ArrayList<String> NAMES = new ArrayList<>();

    static
    {
        IDS.defaultReturnValue(-1);
    }

    /** The default lane every suspending move lands on unless it declares its own. */
    public static final int CAST = id("Cast");

    // Named priority tiers, low to high (design 5.1.6). Plain ints — content may
    // declare any value; these are the documented anchors.
    public static final int BAND_DEFAULT = 200;
    public static final int BAND_ITEM = 400;
    public static final int BAND_CHANNEL = 600;
    public static final int BAND_ACTIVE_STATE = 800;
    public static final int BAND_EXTERNAL = 1000;

    private Lanes() {}

    /** Interns a lane name (verbatim); link-time only — never call on the press path. */
    public static synchronized int id(String name)
    {
        int existing = IDS.getInt(name);
        if (existing >= 0) return existing;
        int id = NAMES.size();
        NAMES.add(name);
        IDS.put(name, id);
        return id;
    }

    /** The interned id, or {@link #NONE} when the spelling was never registered. */
    public static synchronized int idOrNone(String name) {
        return name == null || name.isEmpty() ? NONE : IDS.getInt(name);
    }

    /** The lane's authored spelling (debug/inspect surfaces). */
    public static synchronized String name(int id) {
        return id >= 0 && id < NAMES.size() ? NAMES.get(id) : "<none>";
    }

    public static synchronized int count() {
        return NAMES.size();
    }

    /**
     * Parses an authored band: a named tier ("Default", "Item", "Channel", "ActiveState",
     * "External") or a plain integer. Returns {@code fallback} for null/empty.
     */
    public static int parseBand(String value, int fallback)
    {
        if (value == null || value.isEmpty()) return fallback;
        switch (value)
        {
            case "Default": return BAND_DEFAULT;
            case "Item": return BAND_ITEM;
            case "Channel": return BAND_CHANNEL;
            case "ActiveState": return BAND_ACTIVE_STATE;
            case "External": return BAND_EXTERNAL;
            default:
                try
                {
                    return Integer.parseInt(value);
                }
                catch (NumberFormatException e)
                {
                    return Integer.MIN_VALUE; // caller reports the link error
                }
        }
    }
}
