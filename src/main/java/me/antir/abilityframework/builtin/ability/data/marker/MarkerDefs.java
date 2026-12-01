package me.antir.abilityframework.builtin.ability.data.marker;

import me.antir.abilityframework.data.Names;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * The published table of compiled marker definitions, indexed by interned marker id. Replaced
 * wholesale on reload; live rows hold their {@link MarkerDef} directly and re-link lazily by
 * {@link #generation}.
 *
 * <ul>
 * <li>{@link #NAMES} is never cleared: ids below {@link #MASK_WIDTH} are bits in live components'
 *     {@code presentMask}.</li>
 * <li>A name with no definition is legal: a bare presence tag, testable by {@code Marker.<Id>}.</li>
 * </ul>
 */
public final class MarkerDefs
{
    private static final MarkerDef[] EMPTY = new MarkerDef[0];

    /** Ids below this get a presence bit on the carrier; higher ids cost a scan. */
    public static final int MASK_WIDTH = 64;

    public static final Names NAMES = new Names("marker", 1 << 16);

    /** Sparse: a name with no file has a null here. */
    private static volatile MarkerDef[] byId = EMPTY;

    /** Bumped per install; the first install makes it 1, so a holder at -1 starts stale. */
    private static volatile int generation;

    private MarkerDefs() {}

    /** The id for a marker name, minting one on first sight. */
    public static int id(String name) {
        return NAMES.intern(name);
    }

    /** The id for a name already seen, or {@link Names#UNKNOWN}. Never mints. */
    public static int idOf(@Nullable String name) {
        return NAMES.indexOf(name);
    }

    @Nullable
    public static String nameOf(int id) {
        return NAMES.name(id);
    }

    /** The presence bit for a marker id, or 0 past {@link #MASK_WIDTH}. */
    public static long bit(int markerId) {
        return markerId >= 0 && markerId < MASK_WIDTH ? 1L << markerId : 0L;
    }

    @Nullable
    public static MarkerDef byId(int id)
    {
        MarkerDef[] snapshot = byId;
        return id >= 0 && id < snapshot.length ? snapshot[id] : null;
    }

    @Nullable
    public static MarkerDef byName(@Nullable String name)
    {
        int id = idOf(name);
        return id == Names.UNKNOWN ? null : byId(id);
    }

    /** Replaces the whole table, sized to the intern table so every minted id indexes safely. */
    public static void install(Collection<MarkerDef> defs)
    {
        MarkerDef[] table = new MarkerDef[Math.max(NAMES.size(), 1)];
        for (MarkerDef def : defs)
        {
            if (def == null) continue;
            if (def.id() >= 0 && def.id() < table.length) table[def.id()] = def;
        }
        byId = table;
        generation++;
    }

    public static int generation() {
        return generation;
    }

    /** Every defined marker name, sorted. Not for hot paths. */
    public static List<String> names()
    {
        MarkerDef[] snapshot = byId;
        List<String> out = new ArrayList<>();
        for (MarkerDef def : snapshot)
        {
            if (def != null) out.add(def.name());
        }
        out.sort(String::compareToIgnoreCase);
        return out;
    }

    public static int count()
    {
        MarkerDef[] snapshot = byId;
        int found = 0;
        for (MarkerDef def : snapshot)
        {
            if (def != null) found++;
        }
        return found;
    }
}
