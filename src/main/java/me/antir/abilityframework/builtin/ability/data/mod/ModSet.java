package me.antir.abilityframework.builtin.ability.data.mod;

import java.util.Arrays;

/**
 * The identity of a variant: one ability plus its mods in merge order, each packed with its stack
 * count by {@link ModStack}. Variants are cached per combination, not per entity.
 *
 * <p>The array is a subsequence of the ability's {@code ModRegistry.reaching} list, so it is ordered
 * and deduplicated by construction: equal grants in any order give an equal key.
 */
public final class ModSet
{
    private final int abilityIndex;
    private final int[] mods;
    private final int hash;

    /** Takes ownership of the array; the caller must not keep or mutate it. */
    public ModSet(int abilityIndex, int[] mods)
    {
        this.abilityIndex = abilityIndex;
        this.mods = mods;
        this.hash = 31 * (31 + abilityIndex) + Arrays.hashCode(mods);
    }

    public int abilityIndex() {
        return this.abilityIndex;
    }

    public int size() {
        return this.mods.length;
    }

    /** One packed entry; unpack with {@link ModStack}. */
    public int at(int index) {
        return this.mods[index];
    }

    /** The packed entries. Read-only: this is a live key. */
    public int[] mods() {
        return this.mods;
    }

    @Override
    public int hashCode() {
        return this.hash;
    }

    @Override
    public boolean equals(Object other)
    {
        if (this == other) return true;
        if (!(other instanceof ModSet key)) return false;
        return this.hash == key.hash && this.abilityIndex == key.abilityIndex
            && Arrays.equals(this.mods, key.mods);
    }

    @Override
    public String toString()
    {
        StringBuilder out = new StringBuilder("#").append(this.abilityIndex).append(" +[");
        for (int i = 0; i < this.mods.length; i++)
        {
            if (i > 0) out.append(", ");

            int mod = ModStack.index(this.mods[i]);
            String name = me.antir.abilityframework.builtin.ability.data.registry.ModRegistry.name(mod);
            out.append(name != null ? name : String.valueOf(mod));

            int stacks = ModStack.stacks(this.mods[i]);
            if (stacks > 1) out.append(" x").append(stacks);
        }
        return out.append(']').toString();
    }
}
