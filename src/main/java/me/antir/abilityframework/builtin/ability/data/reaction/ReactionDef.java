package me.antir.abilityframework.builtin.ability.data.reaction;

import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.data.combat.DamageCauses;

/**
 * One compiled {@code Ability/Reactions/*.json} file. Lives in a global table and applies to any
 * victim whose {@code Who} guard (the program's leading {@code Require}) passes. {@code On} and
 * {@code Cause} are the only structural filters; everything else is an ordinary guard.
 */
public final class ReactionDef
{
    private final String name;
    private final int signalId;

    /**
     * The cause family, resolved lazily by name: reactions may compile before {@code DamageCause}
     * loads, and binding early would filter on "unknown" forever.
     */
    private final String causeId;
    private int causeIndex = DamageCauses.UNKNOWN;
    private boolean causeResolved;

    /** Higher runs first; ties keep (stable) asset order. */
    private final int priority;

    private final Program program;

    public ReactionDef(String name, int signalId, String causeId, int priority, Program program)
    {
        this.name = name;
        this.signalId = signalId;
        this.causeId = causeId != null && !causeId.isEmpty() ? causeId : null;
        this.priority = priority;
        this.program = program != null ? program : Program.EMPTY;
        this.causeResolved = this.causeId == null;
    }

    public String name() {
        return this.name;
    }

    public int signalId() {
        return this.signalId;
    }

    public int priority() {
        return this.priority;
    }

    public Program program() {
        return this.program;
    }

    /** Null for "any". Diagnostics only. */
    public String causeId() {
        return this.causeId;
    }

    public boolean isEmpty() {
        return this.program.isEmpty();
    }

    /** True when no cause was declared. */
    public boolean coversCause(int hitCauseIndex)
    {
        if (this.causeId == null) return true;

        if (!this.causeResolved)
        {
            this.causeIndex = DamageCauses.indexOf(this.causeId);
            // Latched only once the cause store answers.
            this.causeResolved = this.causeIndex >= 0;
        }
        return DamageCauses.isA(hitCauseIndex, this.causeIndex);
    }

    @Override
    public String toString()
    {
        return "ReactionDef{" + this.name + ", on=" + this.signalId
            + (this.causeId != null ? ", cause=" + this.causeId : "")
            + (this.priority != 0 ? ", priority=" + this.priority : "") + "}";
    }
}
