package me.antir.abilityframework.builtin.ability.data.program;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.components.AbilityStorageComponent;
import me.antir.abilityframework.builtin.ability.data.LearnedAbility;
import me.antir.abilityframework.builtin.ability.data.cast.Inputs;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * One ability's moves as a page of key slots: what a two-stage kit puts under its slot keys once a
 * technique is opened. Rebuilt on each read (presses and repaints are rare; caching would need
 * invalidating on state, unlock, mod and reload).
 *
 * <ul>
 * <li>Order is the {@code Moves} map's declaration order; no separate page grammar. The first
 *     {@link #SLOT_KEYS} land on slot keys, the next two on free mouse buttons.</li>
 * <li>A move is listed when it has a bind row that answers in the current state with its unlock open
 *     (what {@link MoveBinds#resolve} tests, minus {@code When}).</li>
 * <li>{@code When} is ignored: it changes every instant, and a page press names its move directly.</li>
 * <li>Moves with no bind row (a state's helpers, chain steps) are skipped.</li>
 * </ul>
 */
public final class MovePage
{
    /** Moves the slot keys reach: {@code Ability1}, {@code Ability2}, {@code Ability3}, {@code Use}. */
    public static final int SLOT_KEYS = 4;

    /**
     * Page positions any key reaches: slot keys plus Primary and Secondary. The mouse pair is a
     * fall-through, used only when the open ability binds nothing of its own to that button in the
     * current stance; the interaction decides which reading a press takes.
     */
    public static final int KEYS = 6;

    public static final MovePage EMPTY = new MovePage(new int[0], new String[0], new int[0]);

    private final int[] moves;
    private final String[] names;
    private final int[] inputs;

    private MovePage(int[] moves, String[] names, int[] inputs)
    {
        this.moves = moves;
        this.names = names;
        this.inputs = inputs;
    }

    /** Moves on the page, key slots and overflow together. */
    public int size() {
        return this.moves.length;
    }

    public boolean isEmpty() {
        return this.moves.length == 0;
    }

    public int keyCount() {
        return Math.min(this.moves.length, KEYS);
    }

    /** The declaration index of the move at a page position, or -1. */
    public int moveAt(int index) {
        return index >= 0 && index < this.moves.length ? this.moves[index] : -1;
    }

    public String nameAt(int index) {
        return index >= 0 && index < this.names.length ? this.names[index] : "";
    }

    /** The button ({@link Inputs} id) this move is also bound to; display only. */
    public int inputAt(int index) {
        return index >= 0 && index < this.inputs.length ? this.inputs[index] : Inputs.NONE;
    }

    /**
     * @param compiled the caster's own compiled copy ({@code AbilityPrograms.of}), so mod-added and
     *                 mod-removed moves are reflected
     * @param stateBit the caster's current stance for this ability, as a single bit
     */
    public static MovePage of(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> caster,
                              @Nullable ProgramRegistry.Compiled compiled, long stateBit)
    {
        if (compiled == null) return EMPTY;

        MoveBinds binds = compiled.binds();
        String[] moveNames = compiled.moveNames();
        if (binds == null || binds.isEmpty() || moveNames.length == 0) return EMPTY;

        long unlocked = unlockedMoves(access, caster, compiled.key());

        int[] moves = new int[moveNames.length];
        String[] names = new String[moveNames.length];
        int[] inputs = new int[moveNames.length];
        int at = 0;

        // Loop over moves, not bind rows: rows are sorted by specificity, which would put a crouch
        // variant ahead of the plain move.
        for (int move = 0; move < moveNames.length; move++)
        {
            String name = moveNames[move];
            // The unnamed move is a top-level Execute: the ability itself, not a page entry.
            if (name == null || name.isEmpty()) continue;

            int row = firstReachableRow(binds, move, stateBit, unlocked);
            if (row < 0) continue;

            moves[at] = move;
            names[at] = name;
            inputs[at] = binds.inputAt(row);
            at++;
        }

        if (at == 0) return EMPTY;
        return new MovePage(Arrays.copyOf(moves, at), Arrays.copyOf(names, at), Arrays.copyOf(inputs, at));
    }

    /** The first (narrowest) bind row for a move that answers in this state with these unlocks, or -1. */
    private static int firstReachableRow(MoveBinds binds, int move, long stateBit, long unlocked)
    {
        int rows = binds.rowCount();
        for (int row = 0; row < rows; row++)
        {
            if (binds.moveAt(row) != move) continue;
            if (binds.reachable(row, stateBit, unlocked)) return row;
        }
        return -1;
    }

    /** The caster's unlock mask for this ability (same one the dispatcher reads), or {@link MoveBinds#NOTHING_UNLOCKED}. */
    private static long unlockedMoves(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> caster,
                                      AbilityKey ability)
    {
        if (caster == null || !caster.isValid()) return MoveBinds.NOTHING_UNLOCKED;
        AbilityStorageComponent storage = access.getComponent(caster, AbilityStorageComponent.getComponentType());
        LearnedAbility row = storage != null ? storage.getRow(ability) : null;
        return row != null ? row.unlockedMoves() : MoveBinds.NOTHING_UNLOCKED;
    }
}
