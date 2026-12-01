package me.antir.abilityframework.builtin.ability7.compile;

import me.antir.abilityframework.builtin.ability7.asset.A7ModifierAsset;
import me.antir.abilityframework.builtin.ability7.expr.Expr;

import javax.annotation.Nullable;

/**
 * A compiled modifier: who it reaches and its param folds. Its structural patch stays on the asset and
 * is merged by the structural resolve.
 */
public final class CompiledModifier
{
    public static final int OVERRIDE = 0;
    public static final int ADD = 1;
    public static final int INCREASE = 2;
    public static final int MORE = 3;

    public final int index;
    public final String id;
    public final A7ModifierAsset asset;
    /** Ability asset indices reached by id. */
    public final int[] abilities;
    /** Exact bits of the target labels; an ability is reached when its (parent-expanded) mask shares one. */
    public final long labelMask;
    @Nullable
    public final String[] moves;
    public final int maxStacks;
    public final boolean structural;
    public final Fold[] folds;

    CompiledModifier(int index, String id, A7ModifierAsset asset, int[] abilities, long labelMask, @Nullable String[] moves,
                     int maxStacks, boolean structural, Fold[] folds)
    {
        this.index = index;
        this.id = id;
        this.asset = asset;
        this.abilities = abilities;
        this.labelMask = labelMask;
        this.moves = moves;
        this.maxStacks = maxStacks;
        this.structural = structural;
        this.folds = folds;
    }

    public boolean reaches(int abilityIndex, long abilityLabels)
    {
        for (int a : abilities)
        {
            if (a == abilityIndex) return true;
        }
        return (labelMask & abilityLabels) != 0L;
    }

    /**
     * Whether a fold keyed {@code name} lands on the param slot named {@code slotName} (ability params
     * as {@code X}, move params as {@code Move/X}).
     */
    public boolean foldHits(String name, String slotName)
    {
        int slash = slotName.indexOf('/');
        if (name.indexOf('/') >= 0) return name.equals(slotName);
        if (slash < 0) return moves == null && name.equals(slotName);
        if (!slotName.regionMatches(slash + 1, name, 0, name.length()) || slotName.length() - slash - 1 != name.length()) return false;
        if (moves == null) return true;
        String move = slotName.substring(0, slash);
        for (String m : moves)
        {
            if (m.equals(move)) return true;
        }
        return false;
    }

    /** One bucket entry: {@code param} gets {@code value} (formula over Stacks, Level, Config) in {@code bucket}. */
    public record Fold(String param, int bucket, Expr value) {}
}
