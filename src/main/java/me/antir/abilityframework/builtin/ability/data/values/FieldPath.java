package me.antir.abilityframework.builtin.ability.data.values;

import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.data.Names;

import javax.annotation.Nullable;

/**
 * The matcher surface for one authored number, packed into a single {@code long}: 20 bits of
 * ability id, 8 of move index, 20 of field id. Packed so a wildcard match is one AND and one compare
 * ({@link FieldMatcher#matches}).
 *
 * <ul>
 * <li>A value's own path is always fully concrete; wildcards live only in the matcher's mask.</li>
 * <li>A field's id comes from its authored {@code @Name}, else its JSON key, so {@code "Damage"} the
 *     field and {@code @Damage} the param share one id.</li>
 * <li><b>Never persist a packed path.</b> Both intern tables assign in first-seen order.</li>
 * </ul>
 */
public final class FieldPath
{
    public static final int FIELD_BITS = 20;
    public static final int MOVE_BITS = 8;
    public static final int ABILITY_BITS = 20;

    private static final int MOVE_SHIFT = FIELD_BITS;
    private static final int ABILITY_SHIFT = FIELD_BITS + MOVE_BITS;

    public static final long FIELD_MASK = (1L << FIELD_BITS) - 1L;
    public static final long MOVE_MASK = ((1L << MOVE_BITS) - 1L) << MOVE_SHIFT;
    public static final long ABILITY_MASK = ((1L << ABILITY_BITS) - 1L) << ABILITY_SHIFT;

    public static final int MAX_ABILITIES = 1 << ABILITY_BITS;
    public static final int MAX_MOVES_PER_ABILITY = 1 << MOVE_BITS;
    public static final int MAX_FIELDS = 1 << FIELD_BITS;

    public static final Names ABILITIES = new Names("ability id", MAX_ABILITIES);
    public static final Names FIELDS = new Names("field name", MAX_FIELDS);

    /**
     * The path of a value that belongs to no authored field. Index 0 is burned in both intern tables
     * below so no real path can equal it.
     */
    public static final long NONE = 0L;

    static
    {
        ABILITIES.intern("");
        FIELDS.intern("");
    }

    private FieldPath() {}

    // ======================== PACKING ========================
    public static long of(int abilityId, int moveIndex, int fieldId)
    {
        return ((long) abilityId << ABILITY_SHIFT)
            | (((long) moveIndex << MOVE_SHIFT) & MOVE_MASK)
            | (fieldId & FIELD_MASK);
    }

    public static int abilityId(long path) {
        return (int) (path >>> ABILITY_SHIFT);
    }

    public static int moveIndex(long path) {
        return (int) ((path & MOVE_MASK) >>> MOVE_SHIFT);
    }

    public static int fieldId(long path) {
        return (int) (path & FIELD_MASK);
    }

    /** {@code ValueOverridesComponent} keeps a 64-bit union of these for a cheap "untouched" check. */
    public static long bloomBit(long path) {
        return 1L << (fieldId(path) & 63);
    }

    // ======================== AUTHORING ========================
    /**
     * Parses an authored {@code Match} into {@code out[0]} (path) and {@code out[1]} (mask). Link time
     * only.
     *
     * <table>
     *   <caption>Path forms</caption>
     *   <tr><th>Written</th><th>Ability</th><th>Move</th><th>Field</th></tr>
     *   <tr><td>{@code #Damage}</td><td>ANY</td><td>ANY</td><td>Damage</td></tr>
     *   <tr><td>{@code #Fire_Ball/Damage}</td><td>Fire_Ball</td><td>ANY</td><td>Damage</td></tr>
     *   <tr><td>{@code #Fire_Ball/Cast/Damage}</td><td>Fire_Ball</td><td>Cast</td><td>Damage</td></tr>
     *   <tr><td>{@code #Fire_Ball/*}</td><td>Fire_Ball</td><td>ANY</td><td>ANY</td></tr>
     * </table>
     *
     * <p>Two segments means ability plus field: a bare move name is ambiguous across abilities.
     */
    public static boolean parse(@Nullable String authored, ValueLink link, long[] out)
    {
        out[0] = 0L;
        out[1] = 0L;
        if (authored == null || authored.isEmpty())
        {
            link.error("a field path may not be empty");
            return false;
        }

        int start = authored.charAt(0) == '#' ? 1 : 0;
        int firstSlash = authored.indexOf('/', start);
        int lastSlash = authored.lastIndexOf('/');

        String ability;
        String move;
        String field;
        if (firstSlash < 0)
        {
            ability = "*";
            move = "*";
            field = authored.substring(start);
        }
        else if (firstSlash == lastSlash)
        {
            ability = authored.substring(start, firstSlash);
            move = "*";
            field = authored.substring(firstSlash + 1);
        }
        else
        {
            int secondSlash = authored.indexOf('/', firstSlash + 1);
            if (secondSlash != lastSlash)
            {
                link.error("field path '" + authored + "' has more than three segments"
                    + " (#Ability/Move/Field)");
                return false;
            }
            ability = authored.substring(start, firstSlash);
            move = authored.substring(firstSlash + 1, lastSlash);
            field = authored.substring(lastSlash + 1);
        }

        long path = 0L;
        long mask = 0L;
        if (!isAny(ability))
        {
            int abilityId = AbilityKey.intern(ability).index();
            path |= (long) abilityId << ABILITY_SHIFT;
            mask |= ABILITY_MASK;
        }
        if (!isAny(move))
        {
            if (isAny(ability))
            {
                link.error("field path '" + authored + "' names a move without an ability;"
                    + " a move name is only unique inside one ability");
                return false;
            }
            int index = link.moveIndex(ability, move);
            if (index < 0)
            {
                link.error("field path '" + authored + "' names no move '" + move
                    + "' on ability '" + ability + "'");
                return false;
            }
            if (index >= MAX_MOVES_PER_ABILITY)
            {
                link.error("ability '" + ability + "' has more than " + MAX_MOVES_PER_ABILITY
                    + " moves; '" + move + "' cannot be addressed by a field path");
                return false;
            }
            path |= (long) index << MOVE_SHIFT;
            mask |= MOVE_MASK;
        }
        if (!isAny(field))
        {
            path |= FIELDS.intern(field) & FIELD_MASK;
            mask |= FIELD_MASK;
        }

        out[0] = path;
        out[1] = mask;
        return true;
    }

    private static boolean isAny(String segment) {
        return segment.isEmpty() || "*".equals(segment);
    }

    // ======================== DIAGNOSTICS ========================
    /** Allocates. Link errors, inspect commands and tooltips only. */
    public static String describe(long path, long mask)
    {
        StringBuilder out = new StringBuilder("#");
        out.append((mask & ABILITY_MASK) != 0L ? nameOr(ABILITIES.name(abilityId(path)), abilityId(path)) : "*");
        out.append('/');
        out.append((mask & MOVE_MASK) != 0L ? Integer.toString(moveIndex(path)) : "*");
        out.append('/');
        out.append((mask & FIELD_MASK) != 0L ? nameOr(FIELDS.name(fieldId(path)), fieldId(path)) : "*");
        return out.toString();
    }

    public static String describe(long path) {
        return describe(path, ABILITY_MASK | MOVE_MASK | FIELD_MASK);
    }

    private static String nameOr(@Nullable String name, int index) {
        return name != null ? name : "#" + index;
    }
}
