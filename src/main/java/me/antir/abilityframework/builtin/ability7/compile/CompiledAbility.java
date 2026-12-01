package me.antir.abilityframework.builtin.ability7.compile;

import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.runtime.Hook;

import javax.annotation.Nullable;

/**
 * A resolved ability (D8): the structural result of one ability under one set of structural
 * modifiers, shared by every entity with that set. Numbers are NOT here: each instance bakes its own
 * {@code float[] params} from {@link #paramBase} at its level, folded with its modifiers' stacks.
 *
 * <p>Param layout: the ability's own params first, then each move's params under
 * {@code "Move/Param"}. One flat array per instance, so a read is an array load.
 */
public final class CompiledAbility
{
    public final int index;
    public final String id;
    public final String[] labels;
    public final long labelMask;
    public final int maxLevel;
    public final int group;
    /** Slot by param name (move params as {@code "Move/Param"}). */
    public final Object2IntMap<String> paramSlots;
    public final String[] paramNames;
    /** Base value per slot, before modifiers. Only CONST, LEVEL and BAKE dependencies. */
    public final Expr[] paramBase;
    public final Object2IntMap<String> varSlots;
    public final VarTable vars;
    public final String[] varNames;
    public final float[] varInitial;
    public final CompiledMove[] moves;
    /** Named ref slots ({@code Held}, {@code Domain}) by name. */
    public final Object2IntMap<String> refSlots;
    /** Entity swaps from structural modifiers: entity index to entity index. */
    public final Int2IntMap swaps;
    /** Hash of the structural modifier set this was resolved with; 0 = the base. */
    public final long structuralKey;
    /** The ability's modes, or null when it has none. */
    @Nullable
    public final ModeTable modes;
    /** Floats an instance keeps for ops that bank a remainder ({@code Cooldown} with {@code Step}). */
    public final int bankCount;
    /** Experience curve, taps, level and learn hooks, notices. Never null. */
    public final CompiledProgression progression;
    /** How play unlocks it, or null when only something handing it out can. */
    @Nullable
    public final CompiledUnlock unlock;
    /** Press patterns across the moves (their Token); null = none. */
    @Nullable
    public final CompiledMove.Specials specials;
    /** Each mode keeps its own decks and specials. */
    public final boolean decksPerMode;
    /** {@code Innate}: its keys bind while learned, no loadout slot needed (set once by the compiler). */
    public boolean innate;
    /** {@code Focus.OnEnter}: run when the focus comes onto this ability (FocusKeys). */
    public Hook onFocus = Hook.EMPTY;
    /** {@code Focus.OnLeave}: run when the focus leaves this ability (FocusKeys). */
    public Hook onUnfocus = Hook.EMPTY;

    CompiledAbility(int index, String id, String[] labels, long labelMask, int maxLevel, int group,
                    Object2IntMap<String> paramSlots, String[] paramNames, Expr[] paramBase,
                    Object2IntMap<String> varSlots, VarTable vars,
                    CompiledMove[] moves, Object2IntMap<String> refSlots, Int2IntMap swaps, long structuralKey,
                    @Nullable ModeTable modes, int bankCount, CompiledProgression progression, @Nullable CompiledUnlock unlock,
                    @Nullable CompiledMove.Specials specials, boolean decksPerMode)
    {
        this.specials = specials;
        this.decksPerMode = decksPerMode;
        this.progression = progression;
        this.unlock = unlock;
        this.modes = modes;
        this.bankCount = bankCount;
        this.index = index;
        this.id = id;
        this.labels = labels;
        this.labelMask = labelMask;
        this.maxLevel = maxLevel;
        this.group = group;
        this.paramSlots = paramSlots;
        this.paramNames = paramNames;
        this.paramBase = paramBase;
        this.varSlots = varSlots;
        this.vars = vars;
        this.varNames = vars.names;
        this.varInitial = vars.initial;
        this.moves = moves;
        this.refSlots = refSlots;
        this.swaps = swaps;
        this.structuralKey = structuralKey;
    }

    public int moveIndex(String name)
    {
        for (CompiledMove m : moves)
        {
            if (m.name.equals(name)) return m.index;
        }
        return -1;
    }

    public int swap(int entityIndex) {
        return swaps.getOrDefault(entityIndex, entityIndex);
    }
}
