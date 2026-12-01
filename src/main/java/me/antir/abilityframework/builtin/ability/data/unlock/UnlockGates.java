package me.antir.abilityframework.builtin.ability.data.unlock;

import javax.annotation.Nullable;
import java.util.List;

/**
 * One ability's gates: the one on the ability itself, and one per move. Held on
 * {@code ProgramRegistry.Compiled}. {@link #gatedMask} has a bit per gated move; {@code MoveBinds}
 * bakes the same bit so dispatch tests it against {@code LearnedAbility.unlockedMoves} with one AND.
 * At most {@link #MAX_MOVES} moves, checked at compile.
 */
public final class UnlockGates
{
    private static final UnlockGate[] NO_MOVES = new UnlockGate[0];

    public static final UnlockGates NONE = new UnlockGates(UnlockGate.OPEN, NO_MOVES, 0L);

    /** One per bit of the mask. */
    public static final int MAX_MOVES = 64;

    private final UnlockGate ability;
    /** Parallel to {@code Compiled.moves}; {@link UnlockGate#OPEN} where a move gates nothing. */
    private final UnlockGate[] moves;
    private final long gatedMask;

    private UnlockGates(UnlockGate ability, UnlockGate[] moves, long gatedMask)
    {
        this.ability = ability;
        this.moves = moves;
        this.gatedMask = gatedMask;
    }

    /**
     * Packs an ability's gates, collapsing to {@link #NONE} when nothing is actually gated.
     *
     * @param moves one entry per compiled move, in declaration order; nulls read as open
     */
    public static UnlockGates of(@Nullable UnlockGate ability, @Nullable List<UnlockGate> moves)
    {
        UnlockGate abilityGate = UnlockGate.openOr(ability);

        long mask = 0L;
        int count = moves != null ? moves.size() : 0;
        UnlockGate[] table = count == 0 ? NO_MOVES : new UnlockGate[count];
        for (int i = 0; i < count; i++)
        {
            UnlockGate gate = UnlockGate.openOr(moves.get(i));
            table[i] = gate;
            if (!gate.isOpen() && i < MAX_MOVES) mask |= 1L << i;
        }

        if (abilityGate.isOpen() && mask == 0L) return NONE;
        return new UnlockGates(abilityGate, mask == 0L ? NO_MOVES : table, mask);
    }

    public boolean isEmpty() {
        return this.ability.isOpen() && this.gatedMask == 0L;
    }

    public UnlockGate ability() {
        return this.ability;
    }

    /** The gate on a move, or {@link UnlockGate#OPEN} when it has none. */
    public UnlockGate move(int index) {
        return index >= 0 && index < this.moves.length ? this.moves[index] : UnlockGate.OPEN;
    }

    /** Bit per move that declares a gate. */
    public long gatedMask() {
        return this.gatedMask;
    }

    public boolean isMoveGated(int index) {
        return index >= 0 && index < MAX_MOVES && (this.gatedMask & (1L << index)) != 0L;
    }

    @Override
    public String toString() {
        return "UnlockGates{" + this.ability + ", moves=" + Long.toBinaryString(this.gatedMask) + "}";
    }
}
