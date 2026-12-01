package me.antir.abilityframework.builtin.ability.data.mod;

/**
 * A mod index (low 20 bits) and its stack count (next 11 bits) packed into one positive int, so the
 * count travels with the index through every mod {@code int[]} (a variant at two stacks is a
 * different program). Zero stacks is not representable.
 */
public final class ModStack
{
    private static final int INDEX_BITS = 20;
    private static final int INDEX_MASK = (1 << INDEX_BITS) - 1;

    /** Ceiling on {@code Stacking.Max}. */
    public static final int MAX_STACKS = (1 << 11) - 1;

    private ModStack() {}

    /** Packs one entry, clamping the count to {@code 1..MAX_STACKS}. */
    public static int pack(int modIndex, int stacks)
    {
        int count = stacks < 1 ? 1 : Math.min(stacks, MAX_STACKS);
        return (modIndex & INDEX_MASK) | (count << INDEX_BITS);
    }

    public static int index(int packed) {
        return packed & INDEX_MASK;
    }

    public static int stacks(int packed) {
        return packed >>> INDEX_BITS;
    }
}
