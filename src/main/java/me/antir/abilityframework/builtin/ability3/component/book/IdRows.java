package me.antir.abilityframework.builtin.ability3.component.book;

import it.unimi.dsi.fastutil.Hash;
import it.unimi.dsi.fastutil.objects.Object2IntOpenCustomHashMap;

import java.util.Arrays;

/**
 * A case-insensitive ability-id -> row index, shared by every id-keyed ability component.
 *
 * <p>Ability data used to be addressed by SLOT INDEX, which quietly made every component depend on
 * {@code AbilitySlots}' ordering: removing one slot had to compact the level, xp, state and
 * cooldown arrays in lockstep, and a writer that forgot one re-attributed a player's progress to a
 * different ability. Keying by id removes the dependency outright — a component can be absent,
 * shorter, or in a different order and still be correct on its own.
 *
 * <p>Ids are compared case-insensitively (the convention at 81 sites across the package) via a
 * hash STRATEGY rather than by canonicalising the key, so a lookup allocates nothing.
 */
public final class IdRows
{
    /** Case-insensitive hashing that allocates no lowercase copy per lookup. */
    private static final Hash.Strategy<String> CASE_INSENSITIVE = new Hash.Strategy<>()
    {
        @Override
        public int hashCode(String value)
        {
            if (value == null) return 0;
            int hash = 0;
            for (int i = 0; i < value.length(); i++) hash = 31 * hash + Character.toLowerCase(value.charAt(i));
            return hash;
        }

        @Override
        public boolean equals(String a, String b) {
            return a == null ? b == null : a.equalsIgnoreCase(b);
        }
    };

    static final String[] NO_STRINGS = new String[0];

    private String[] ids = NO_STRINGS;
    /** Lazily built; dropped whenever {@link #ids} changes shape. */
    private transient Object2IntOpenCustomHashMap<String> index;

    public int size() {
        return ids.length;
    }

    public String[] ids() {
        return ids;
    }

    public String idAt(int row) {
        return ids[row];
    }

    /** Replaces the id column wholesale (the codec's decode path). */
    public void setIds(String[] value)
    {
        ids = value != null ? value : NO_STRINGS;
        index = null;
    }

    /** The row for this id, or -1 when the table has never held it. */
    public int rowOf(String abilityId)
    {
        if (abilityId == null || ids.length == 0) return -1;
        Object2IntOpenCustomHashMap<String> map = index;
        if (map == null || map.size() != ids.length)
        {
            map = new Object2IntOpenCustomHashMap<>(Math.max(2, ids.length), CASE_INSENSITIVE);
            map.defaultReturnValue(-1);
            for (int row = 0; row < ids.length; row++) map.put(ids[row], row);
            index = map;
        }
        return map.getInt(abilityId);
    }

    /**
     * The row for this id, appending one when absent.
     *
     * @return the row, and {@code true} from {@link #grew()} when a row was added
     */
    public int ensureRow(String abilityId)
    {
        int row = rowOf(abilityId);
        if (row >= 0)
        {
            grew = false;
            return row;
        }
        row = ids.length;
        ids = Arrays.copyOf(ids, row + 1);
        ids[row] = abilityId;
        index = null;
        grew = true;
        return row;
    }

    private transient boolean grew;

    /** Whether the last {@link #ensureRow} appended rather than found. */
    public boolean grew() {
        return grew;
    }

    /**
     * Drops the id's row.
     *
     * @return the removed row index, or -1 when absent — callers compact their own value columns
     * at that index
     */
    public int removeRow(String abilityId)
    {
        int row = rowOf(abilityId);
        if (row < 0) return -1;
        String[] next = new String[ids.length - 1];
        for (int i = 0, j = 0; i < ids.length; i++)
            if (i != row) next[j++] = ids[i];

        ids = next;
        index = null;
        return row;
    }

    /** Removes the entry at {@code row} from a parallel int column. */
    public static int[] removeAt(int[] column, int row, int size)
    {
        if (column == null || row < 0 || row >= column.length) return column;
        int[] next = new int[Math.max(0, size - 1)];
        for (int i = 0, j = 0; i < column.length && j < next.length; i++)
            if (i != row) next[j++] = column[i];

        return next;
    }

    /** Removes the entry at {@code row} from a parallel String column. */
    public static String[] removeAt(String[] column, int row, int size)
    {
        if (column == null || row < 0 || row >= column.length) return column;
        String[] next = new String[Math.max(0, size - 1)];
        for (int i = 0, j = 0; i < column.length && j < next.length; i++)
            if (i != row) next[j++] = column[i];

        return next;
    }

    /** Grows a parallel int column to {@code size}, filling new entries with {@code fill}. */
    public static int[] fit(int[] column, int size, int fill)
    {
        if (column != null && column.length == size) return column;
        int[] next = new int[size];
        if (fill != 0) Arrays.fill(next, fill);
        if (column != null) System.arraycopy(column, 0, next, 0, Math.min(column.length, size));
        return next;
    }

    /** Grows a parallel String column to {@code size}, filling new entries with {@code fill}. */
    public static String[] fit(String[] column, int size, String fill)
    {
        if (column != null && column.length == size) return column;
        String[] next = new String[size];
        Arrays.fill(next, fill);
        if (column != null) System.arraycopy(column, 0, next, 0, Math.min(column.length, size));
        return next;
    }

    public void load(IdRows other)
    {
        ids = other.ids.clone();
        index = null;
    }
}
