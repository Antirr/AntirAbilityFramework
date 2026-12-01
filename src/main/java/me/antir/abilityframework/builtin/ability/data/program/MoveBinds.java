package me.antir.abilityframework.builtin.ability.data.program;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.cast.Inputs;
import me.antir.abilityframework.builtin.ability.data.values.Predicate;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Which of an ability's moves a button press means: parallel row arrays plus a CSR index by input.
 * Resolving walks only the pressed button's rows, testing state mask, unlock bit and condition.
 *
 * <p>Rows are sorted at compile so declaration order does not decide; per input the key is:
 * <ol>
 *   <li>Gated (behind an {@code Unlock}) before ungated: the unlocked variant upgrades the button.</li>
 *   <li>Condition count, descending. A superset has more conditions, so this orders supersets first
 *       without a superset test (which would not be a valid total order for the sort).</li>
 *   <li>State-scoped before shared.</li>
 *   <li>{@code Priority}, descending.</li>
 *   <li>Declaration order, for stability.</li>
 * </ol>
 * Rows no rule separates are reported at compile against both move names.
 */
public final class MoveBinds
{
    /** What a move with no {@code State} compiles to. */
    public static final long EVERY_STATE = -1L;

    public static final MoveBinds NONE = new MoveBinds(new int[0], new long[0], new Predicate[0][],
        new long[0], new int[] { 0 });

    /**
     * Unlock mask for a caster with no row for the ability (e.g. an ability-bound item's wielder):
     * ungated moves work, gated ones do not.
     */
    public static final long NOTHING_UNLOCKED = 0L;

    public static final int NO_MOVE = -1;

    private final int[] move;
    private final long[] states;
    /** The row's conditions, ANDed; null when none. Kept as a set so the sort can count conjuncts. */
    private final Predicate[][] when;

    /** The single unlock bit this row's move needs, or 0 when ungated (passes the test for free). */
    private final long[] gateBit;

    /** CSR index: input {@code i} owns rows {@code [byInput[i], byInput[i + 1])}. */
    private final int[] byInput;

    private MoveBinds(int[] move, long[] states, Predicate[][] when, long[] gateBit, int[] byInput)
    {
        this.move = move;
        this.states = states;
        this.when = when;
        this.gateBit = gateBit;
        this.byInput = byInput;
    }

    public boolean isEmpty() {
        return this.move.length == 0;
    }

    public int size() {
        return this.move.length;
    }

    /**
     * The move a press resolves to, or {@link #NO_MOVE}.
     *
     * @param input    the button, interned through {@link Inputs}
     * @param stateBit the caster's current state for this ability, as a single bit
     * @param unlocked the caster's {@code LearnedAbility.unlockedMoves}, or
     *                 {@link #NOTHING_UNLOCKED} when they have no row for this ability
     */
    public int resolve(AbilityContext ctx, int input, long stateBit, long unlocked)
    {
        int[] index = this.byInput;
        if (input < 0 || input + 1 >= index.length) return NO_MOVE;

        int end = index[input + 1];
        for (int i = index[input]; i < end; i++)
        {
            if ((this.states[i] & stateBit) == 0) continue;
            // A locked move is absent, not refusing: the press falls through to the ungated sibling.
            if ((this.gateBit[i] & unlocked) != this.gateBit[i]) continue;
            if (satisfied(this.when[i], ctx)) return this.move[i];
        }
        return NO_MOVE;
    }

    private static boolean satisfied(@Nullable Predicate[] guards, AbilityContext ctx)
    {
        if (guards == null) return true;
        for (Predicate guard : guards)
        {
            if (!guard.test(ctx)) return false;
        }
        return true;
    }

    /** The move at a row, in the order a press meets them (sorted order is behaviour). */
    public int moveAt(int row) {
        return row >= 0 && row < this.move.length ? this.move[row] : NO_MOVE;
    }

    public long statesAt(int row) {
        return row >= 0 && row < this.states.length ? this.states[row] : 0L;
    }

    public boolean binds(int input)
    {
        int[] index = this.byInput;
        return input >= 0 && input + 1 < index.length && index[input] < index[input + 1];
    }

    // ======================== ENUMERATION ========================
    // Read-only listing accessors (e.g. MovePage); not on the dispatch path.
    public int rowCount() {
        return this.move.length;
    }

    /** The button a row is filed under (linear walk of the CSR index), or {@link Inputs#NONE}. */
    public int inputAt(int row)
    {
        if (row < 0 || row >= this.move.length) return Inputs.NONE;
        int[] index = this.byInput;
        for (int i = 0; i + 1 < index.length; i++)
        {
            if (row >= index[i] && row < index[i + 1]) return i;
        }
        return Inputs.NONE;
    }

    /** Everything {@link #resolve} tests for a row except {@code When} (see {@link MovePage}). */
    public boolean reachable(int row, long stateBit, long unlocked)
    {
        if (row < 0 || row >= this.move.length) return false;
        if ((this.states[row] & stateBit) == 0) return false;
        return (this.gateBit[row] & unlocked) == this.gateBit[row];
    }

    // ======================== BUILDING ========================
    /** Collects rows as the compiler walks the moves; sorts, diagnoses and packs them once. */
    public static final class Builder
    {
        private final List<Row> rows = new ArrayList<>();

        /**
         * @param conjuncts the authored condition strings, for the ambiguity report only
         */
        public void add(String moveName, int moveIndex, int input, long states, @Nullable Predicate[] when,
                        String[] conjuncts, int priority)
        {
            this.rows.add(new Row(moveName, moveIndex, input, states,
                when != null && when.length > 0 ? when : null,
                conjuncts != null ? conjuncts : new String[0], priority, this.rows.size()));
        }

        public boolean isEmpty() {
            return this.rows.isEmpty();
        }

        /**
         * Sorts, reports what no rule separates, and packs. The gate mask is applied here because it
         * is only complete once every move has compiled.
         *
         * @param gatedMask bit per move that declares an {@code Unlock}
         */
        public MoveBinds build(java.util.function.BiConsumer<String, String> warn, long gatedMask)
        {
            if (this.rows.isEmpty()) return NONE;

            this.rows.sort((a, b) ->
            {
                if (a.input != b.input) return Integer.compare(a.input, b.input);
                // Gated first, else the ungated base would answer every press.
                int gated = Boolean.compare(isGated(b, gatedMask), isGated(a, gatedMask));
                if (gated != 0) return gated;
                int count = Integer.compare(b.conjuncts.length, a.conjuncts.length);
                if (count != 0) return count;
                int scoped = Boolean.compare(b.states != EVERY_STATE, a.states != EVERY_STATE);
                if (scoped != 0) return scoped;
                int priority = Integer.compare(b.priority, a.priority);
                return priority != 0 ? priority : Integer.compare(a.order, b.order);
            });

            report(warn, gatedMask);

            int count = this.rows.size();
            int[] move = new int[count];
            long[] states = new long[count];
            Predicate[][] when = new Predicate[count][];
            long[] gateBit = new long[count];

            int inputs = 0;
            for (Row row : this.rows) inputs = Math.max(inputs, row.input);

            int[] byInput = new int[inputs + 2];
            for (int i = 0; i < count; i++)
            {
                Row row = this.rows.get(i);
                move[i] = row.moveIndex;
                states[i] = row.states;
                when[i] = row.when;
                gateBit[i] = isGated(row, gatedMask) ? 1L << row.moveIndex : 0L;
                byInput[row.input + 1]++;
            }
            for (int i = 1; i < byInput.length; i++)
                byInput[i] += byInput[i - 1];

            return new MoveBinds(move, states, when, gateBit, byInput);
        }

        private static boolean isGated(Row row, long gatedMask) {
            return row.moveIndex < 64 && (gatedMask & (1L << row.moveIndex)) != 0L;
        }

        /** Reports unreachable and ambiguous rows the sort cannot fix. Quadratic over a few rows. */
        private void report(java.util.function.BiConsumer<String, String> warn, long gatedMask)
        {
            for (int i = 0; i < this.rows.size(); i++)
            {
                Row first = this.rows.get(i);
                for (int j = i + 1; j < this.rows.size(); j++)
                {
                    Row second = this.rows.get(j);
                    if (first.input != second.input) break;
                    if ((first.states & second.states) == 0) continue;
                    // A gated move shadowing its ungated sibling is intended.
                    if (isGated(first, gatedMask) != isGated(second, gatedMask)) continue;

                    if (first.conjuncts.length == 0 && second.conjuncts.length == 0)
                    {
                        warn.accept(second.name, "is unreachable: '" + first.name + "' already takes "
                            + Inputs.name(first.input) + " in the same state with no condition."
                            + " Give one of them a When, a State, or a different button");
                        continue;
                    }

                    if (first.conjuncts.length != second.conjuncts.length) continue;
                    if (first.priority != second.priority) continue;
                    // "Held.X" beside "!Held.X" is exhaustive, not ambiguous.
                    if (opposed(first, second)) continue;
                    if ((first.states != EVERY_STATE) != (second.states != EVERY_STATE)) continue;
                    if (sameConditions(first, second))
                    {
                        warn.accept(second.name, "has the same condition as '" + first.name + "' on "
                            + Inputs.name(first.input) + "; only one of them can ever run");
                        continue;
                    }
                    warn.accept(second.name, "and '" + first.name + "' both take "
                        + Inputs.name(first.input) + " under conditions neither of which is narrower"
                        + " than the other; declaration order decides. Give one a Priority to say"
                        + " which you meant");
                }
            }
        }

        /** Whether the rows carry a condition and its textual {@code !} negation. */
        private static boolean opposed(Row a, Row b)
        {
            for (String condition : a.conjuncts)
            {
                String negated = condition.startsWith("!") ? condition.substring(1).trim() : "!" + condition;
                for (String other : b.conjuncts)
                {
                    if (negated.equals(other)) return true;
                }
            }
            return false;
        }

        /** Set equality over the authored conjuncts (lengths already equal). */
        private static boolean sameConditions(Row a, Row b)
        {
            for (String condition : a.conjuncts)
            {
                boolean found = false;
                for (String other : b.conjuncts)
                {
                    if (condition.equals(other))
                    {
                        found = true;
                        break;
                    }
                }
                if (!found) return false;
            }
            return true;
        }

        private record Row(String name, int moveIndex, int input, long states, @Nullable Predicate[] when,
                           String[] conjuncts, int priority, int order) {}
    }
}
