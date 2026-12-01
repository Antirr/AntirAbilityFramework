package me.antir.abilityframework.builtin.ability.data.registry;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityMod;
import me.antir.abilityframework.data.Names;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The published table of compiled mods and, per ability, which mods can reach it. Installed wholesale
 * on load.
 *
 * <ul>
 * <li>Targeting (tag or wildcard) is resolved once at load as a cross product, stored as one
 *     {@code int[]} per ability, ascending by (priority, index).</li>
 * <li>That order makes variants deterministic: intersecting an entity's unordered live mods with it
 *     yields the merge order, so equal mod sets compile the same document.</li>
 * </ul>
 */
public final class ModRegistry
{
    private static final int[] NO_MODS = new int[0];

    /**
     * Mod ids, in their own space (not {@code FieldPath.ABILITIES}, whose index is packed into path
     * bits). Assignments survive a reload because live rows hold indices; the persisted form is the
     * spelling ({@code AbilityModsComponent}).
     */
    public static final Names IDS = new Names("ability mod id", 1 << 16);

    private static volatile Object2ObjectMap<String, AbilityMod> byId = new Object2ObjectOpenHashMap<>();
    private static volatile AbilityMod[] byIndex = new AbilityMod[0];

    /** Indexed by {@code FieldPath.ABILITIES} index; null where no mod reaches. */
    private static volatile int[][] byAbility = new int[0][];

    private ModRegistry() {}

    // ======================== INSTALLING ========================
    /** Load time only. {@code abilities} is every compiled ability, for the cross product. */
    public static void install(List<AbilityMod> mods, List<ProgramRegistry.Compiled> abilities)
    {
        Object2ObjectMap<String, AbilityMod> table = new Object2ObjectOpenHashMap<>(mods.size());
        int widest = 0;
        for (AbilityMod mod : mods)
        {
            table.put(mod.id(), mod);
            widest = Math.max(widest, mod.index());
        }

        AbilityMod[] dense = new AbilityMod[mods.isEmpty() ? 0 : widest + 1];
        for (AbilityMod mod : mods)
            dense[mod.index()] = mod;

        // Sorted once so every per-ability list comes out in merge order.
        List<AbilityMod> ordered = new ArrayList<>(mods);
        ordered.sort(Comparator.comparingInt(AbilityMod::priority).thenComparingInt(AbilityMod::index));

        int abilityWidth = 0;
        for (ProgramRegistry.Compiled ability : abilities)
            abilityWidth = Math.max(abilityWidth, ability.abilityIndex());

        int[][] reach = new int[abilities.isEmpty() ? 0 : abilityWidth + 1][];
        if (!ordered.isEmpty())
        {
            IntArrayList scratch = new IntArrayList();
            for (ProgramRegistry.Compiled ability : abilities)
            {
                scratch.clear();
                for (AbilityMod mod : ordered)
                {
                    if (mod.targets().reaches(ability)) scratch.add(mod.index());
                }
                int index = ability.abilityIndex();
                if (index >= 0 && index < reach.length && !scratch.isEmpty())
                    reach[index] = scratch.toIntArray();
            }
        }

        byId = table;
        byIndex = dense;
        byAbility = reach;
    }

    // ======================== READING ========================
    /** In merge order; never null. */
    public static int[] reaching(int abilityIndex)
    {
        int[][] table = byAbility;
        if (abilityIndex < 0 || abilityIndex >= table.length) return NO_MODS;
        int[] mods = table[abilityIndex];
        return mods != null ? mods : NO_MODS;
    }

    public static boolean anyReaches(int abilityIndex) {
        return reaching(abilityIndex).length > 0;
    }

    @Nullable
    public static AbilityMod of(@Nullable String id) {
        return id == null ? null : byId.get(id);
    }

    @Nullable
    public static AbilityMod at(int index)
    {
        AbilityMod[] dense = byIndex;
        return index >= 0 && index < dense.length ? dense[index] : null;
    }

    @Nullable
    public static String name(int index)
    {
        AbilityMod mod = at(index);
        return mod != null ? mod.id() : IDS.name(index);
    }

    public static boolean isEmpty() {
        return byIndex.length == 0;
    }

    public static int count() {
        return byId.size();
    }

    /** Sorted; for tab completion and listings only. */
    public static List<String> ids()
    {
        List<String> ids = new ArrayList<>(byId.keySet());
        ids.sort(String::compareToIgnoreCase);
        return ids;
    }
}
