package me.antir.abilityframework.builtin.ability.builtin.abilityradial.data;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.control.Branch;
import me.antir.abilityframework.builtin.ability.data.actions.control.Jump;
import me.antir.abilityframework.builtin.ability.data.actions.control.Stop;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.values.Predicate;
import me.antir.abilityframework.builtin.radial.RadialContext;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Recognises a toggle move by the shape of its compiled code, so a wheel can list an ability's
 * on/off choices without an authored list.
 *
 * <pre>{@code
 * "Do": [                                   // bail out of the true arm
 *   { "If": "Marker.Blue_Fists",
 *     "Then": [ ...turn it off..., { "Stop": true } ] },
 *   ...turn it on...
 * ]
 *
 * "Do": [                                   // two arms and nothing after them
 *   { "Charge": { ... } },
 *   { "If": "Reinforced", "Then": [ ...off... ], "Else": [ ...on... ] }
 * ]
 * }</pre>
 *
 * <ul>
 * <li>Only top-level branches count: the scan steps over a branch's whole span, since a lowered
 *     branch's nesting is a span in the flat instruction array.</li>
 * <li>The test must be a bare truthiness read ({@link Predicate#isTruthTest}), which excludes
 *     arithmetic guards and lets {@link #isOn} re-run the move's own test.</li>
 * <li>Both directions must be reachable and do something ({@link #switches}).</li>
 * </ul>
 */
public final class MoveToggle
{
    private MoveToggle() {}

    // ======================== DETECTION ========================
    /** The move's on/off test, or null when this move is not a toggle. */
    @Nullable
    public static Predicate probe(@Nullable Program move)
    {
        if (move == null || move.isEmpty()) return null;

        int end = move.length();
        int pc = 0;
        while (pc < end)
        {
            if (!(move.at(pc) instanceof Branch branch))
            {
                pc++;
                continue;
            }

            // An Else compiles to a forward skip-over Jump just before the false target; a backward
            // Jump there is a loop's back edge.
            int target = branch.getTarget();
            Jump over = target >= 1 && target <= end
                && move.atOrNull(target - 1) instanceof Jump jump && jump.getTarget() > target
                ? jump : null;

            int span = over != null ? over.getTarget() : target;
            if (branch.getPredicate().isTruthTest() && switches(move, pc + 1, target, over, end))
                return branch.getPredicate();

            // Skip the whole structure: a branch inside this one belongs to it.
            pc = Math.max(span, pc + 1);
        }
        return null;
    }

    public static boolean isToggle(@Nullable Program move) {
        return probe(move) != null;
    }

    /**
     * Whether the branch's two directions are the move's two outcomes.
     *
     * <ul>
     * <li>With an {@code Else}: both arms non-empty and nothing after the branch (a shared tail makes
     *     it a mid-move decision; common teardown belongs in {@code Finally}).</li>
     * <li>Without: the true arm must {@code Stop} and code must follow the branch for the false path.</li>
     * </ul>
     *
     * @param trueFrom first instruction of the true arm
     * @param target   where the branch sends a failed test
     * @param over     the skip-over jump when an {@code Else} was authored, else null
     */
    private static boolean switches(Program move, int trueFrom, int target, @Nullable Jump over, int end)
    {
        if (over != null)
        {
            int trueEnd = target - 1;
            return trueFrom < trueEnd && target < over.getTarget() && over.getTarget() >= end;
        }
        return trueFrom < target && target < end && terminates(move, trueFrom, target);
    }

    /** Whether this arm stops the move rather than falling into the false path's tail. */
    private static boolean terminates(Program move, int from, int to)
    {
        for (int pc = from; pc < to; pc++)
        {
            if (move.at(pc) instanceof Stop) return true;
        }
        return false;
    }

    // ======================== STATE ========================
    /**
     * Whether the toggle is on, by running the move's own test in a probing context
     * ({@link AbilityNodes#context}). False for a non-toggle.
     */
    public static boolean isOn(@Nonnull RadialContext ctx, @Nonnull String abilityId,
                               @Nonnull String moveName, @Nullable Program move)
    {
        Predicate probe = probe(move);
        if (probe == null) return false;

        AbilityContext probing = AbilityNodes.context(ctx, abilityId, moveName);
        return probing != null && probe.test(probing);
    }
}
