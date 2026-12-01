package me.antir.abilityframework.builtin.ability.data.cooldown;

import me.antir.abilityframework.data.Names;
import me.antir.abilityframework.data.Tags;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The cooldown keyspace. One flat string space:
 * <ul>
 * <li>{@code Fire_Ball}: the ability's own row.</li>
 * <li>{@code Fire_Ball/Cast}: one move's row, independent of the ability's and its siblings'.</li>
 * <li>{@code @arcane.output.lapse}: a tag row. It holds a filter, not a list of abilities, and gates
 *     any ability whose tags match (learned or not), checked on the spot.</li>
 * </ul>
 * Ids are interned (runtime only, order shifts with the asset set); the spelling is what persists. A
 * tag row's spelling is its filter ({@link #filterOf}).
 */
public final class CooldownKeys
{
    /** Prefix of a tag row, so a filter never collides with an ability id. */
    public static final char TAG_SIGIL = '@';

    /** Its own id space, never shared with ability indices. */
    public static final Names NAMES = new Names("cooldown key", 1 << 16);

    public static final int UNKNOWN = Names.UNKNOWN;

    private CooldownKeys() {}

    /** The ability-wide row, armed by an ability-level {@code Resources} block. */
    public static int ability(String abilityId) {
        return NAMES.intern(abilityId);
    }

    public static int move(String abilityId, @Nullable String moveName)
    {
        return moveName == null || moveName.isEmpty()
            ? NAMES.intern(abilityId)
            : NAMES.intern(abilityId + '/' + moveName);
    }

    /** The row a tag filter arms. Two abilities naming the same filter arm the same row. */
    public static int tag(@Nullable List<String> filter) {
        return NAMES.intern(spell(filter));
    }

    /**
     * The canonical spelling of a filter: sigil plus sorted, deduplicated, comma-joined paths. It is
     * persisted, so {@link #filterOf} must read back exactly what this writes.
     */
    public static String spell(@Nullable List<String> filter)
    {
        if (filter == null || filter.isEmpty()) return String.valueOf(TAG_SIGIL);

        List<String> paths = new ArrayList<>(filter.size());
        for (String path : filter)
        {
            // A path containing a comma would not round-trip, so it is dropped.
            if (path != null && !path.isEmpty() && path.indexOf(',') < 0 && !paths.contains(path)) paths.add(path);
        }
        Collections.sort(paths);
        return TAG_SIGIL + String.join(",", paths);
    }

    /** Rebuilds a filter from a tag row's spelling; {@link Tags#EMPTY} (matches nothing) otherwise. */
    public static Tags filterOf(@Nullable String key)
    {
        if (!isTagRow(key) || key.length() < 2) return Tags.EMPTY;
        return tags(List.of(key.substring(1).split(",")));
    }

    /**
     * Interns a filter, answering {@link Tags#EMPTY} when the engine's tag table is not up (unit
     * tests, compiles before the asset registry).
     */
    public static Tags tags(@Nullable List<String> filter)
    {
        if (filter == null || filter.isEmpty()) return Tags.EMPTY;
        try
        {
            return Tags.ofPaths(filter);
        }
        catch (RuntimeException | LinkageError e)
        {
            return Tags.EMPTY;
        }
    }

    /**
     * As {@link #tags}, for a declaration: each dotted value also carries its prefixes, so
     * {@code technique.cursed.reversal} matches a filter naming {@code technique.cursed}. Never
     * expand filters too, or a narrow filter would match the subtree above it.
     */
    public static Tags tagsExpanded(@Nullable List<String> declared)
    {
        if (declared == null || declared.isEmpty()) return Tags.EMPTY;
        try
        {
            return Tags.ofPathsExpanded(declared);
        }
        catch (RuntimeException | LinkageError e)
        {
            return Tags.EMPTY;
        }
    }

    /** The id for a spelling without interning one, or {@link #UNKNOWN}. */
    public static int indexOf(@Nullable String key) {
        return NAMES.indexOf(key);
    }

    @Nullable
    public static String name(int keyId) {
        return NAMES.name(keyId);
    }

    /** Re-interns a decoded spelling (load path). */
    public static int resolve(@Nullable String key) {
        return key == null || key.isEmpty() ? UNKNOWN : NAMES.intern(key);
    }

    public static boolean isTagRow(@Nullable String key) {
        return key != null && !key.isEmpty() && key.charAt(0) == TAG_SIGIL;
    }
}
