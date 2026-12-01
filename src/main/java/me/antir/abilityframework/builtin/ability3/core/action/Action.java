package me.antir.abilityframework.builtin.ability3.core.action;

import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * One executable instruction (design doc 4.1). There is no Action/CompiledAction split:
 * the no-strings/no-lookups guarantee comes from the self-resolving field types
 * (ScaledFloat, StatRef, ...) resolved in {@link #link}. Control-flow actions expose
 * their child blocks via {@link #compileChildren}; leaf actions are oblivious.
 */
public interface Action
{
    void execute(AbilityContext ctx);

    /** Resolve smart fields; record problems on the context (load-time failure). */
    default void link(LinkContext ctx) {}

    /** Control-flow actions compile their child ActionLists here. */
    default void compileChildren(ProgramBuilder builder) {}

    /**
     * Whether executing this action observably changes nothing (a pure guard: it only reads
     * state and may set {@code ctx.result = FAILED}). Pure actions may sit in a program's
     * GATE prefix (before the commit marker — they run at activation, before any windup) and
     * may be PROBED by {@code If}/{@code Not}/the AI without committing anything. Anything
     * that mutates — spends, writes components, spawns, plays effects — must return false
     * (the default).
     */
    default boolean sideEffectFree() { return false; }
}
