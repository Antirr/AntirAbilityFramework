package me.antir.abilityframework.builtin.ability.data.keys;

import java.util.Arrays;

/**
 * Which keys one ability declares, and therefore which slots its casts allocate. Undeclared keys cost
 * nothing and read their identity. Declaration is inferred from use (a {@code Modify} or
 * {@code $Name}), stated in a {@code "Data"} block, or supplied by a subclassed asset.
 */
public final class DeclaredKeys
{
    private static final int[] NO_IDS = new int[0];

    public static final DeclaredKeys NONE = new DeclaredKeys(NO_IDS);

    /** Registered key ids, ASCENDING. The index into this array IS the cast slot. */
    private final int[] keyIds;

    private DeclaredKeys(int[] keyIds) {
        this.keyIds = keyIds;
    }

    /** Builds a table from key ids in any order; duplicates collapse. */
    public static DeclaredKeys of(int... keyIds)
    {
        if (keyIds == null || keyIds.length == 0) return NONE;

        int[] sorted = keyIds.clone();
        Arrays.sort(sorted);

        int unique = 0;
        for (int i = 0; i < sorted.length; i++)
        {
            if (i > 0 && sorted[i] == sorted[i - 1]) continue;
            sorted[unique++] = sorted[i];
        }
        return new DeclaredKeys(unique == sorted.length ? sorted : Arrays.copyOf(sorted, unique));
    }

    /** The cast slot for a key, or -1 when this ability does not declare it. */
    public int slotOf(int keyId)
    {
        int[] ids = this.keyIds;
        int low = 0;
        int high = ids.length - 1;
        while (low <= high)
        {
            int mid = (low + high) >>> 1;
            int value = ids[mid];
            if (value == keyId) return mid;
            if (value < keyId) low = mid + 1;
            else high = mid - 1;
        }
        return -1;
    }

    public int count() {
        return this.keyIds.length;
    }

    public int keyIdAt(int slot) {
        return this.keyIds[slot];
    }

    public boolean isEmpty() {
        return this.keyIds.length == 0;
    }
}
