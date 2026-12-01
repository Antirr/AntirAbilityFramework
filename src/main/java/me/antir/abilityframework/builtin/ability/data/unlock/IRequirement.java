package me.antir.abilityframework.builtin.ability.data.unlock;

import javax.annotation.Nullable;

/**
 * One condition on an entity, asked outside any cast (unlike a {@code Require} action). One stateless
 * instance per authored requirement, shared by every entity; per-entity state belongs in
 * {@link RequirementContext}.
 */
public interface IRequirement
{
    IRequirement[] EMPTY_ARRAY = new IRequirement[0];

    boolean isMet(RequirementContext ctx);

    /**
     * Names the signals that could change {@link #isMet}'s answer; gates are re-tested only when one
     * is raised. Over-declaring costs a wasted test, under-declaring a gate that never opens. The
     * default is {@link SignalSink#polled()} (slow sweep).
     */
    default void collectSignals(SignalSink sink) {
        sink.polled();
    }

    /**
     * A short player-facing phrase, e.g. {@code "Pull Orb level 5"}, or null for the caller's
     * fallback. Resolved once at compile.
     */
    @Nullable
    default String describe() {
        return null;
    }

    interface SignalSink
    {
        /** @param signal the signal name, composed through {@link Signals#of} */
        void watch(String signal);

        /** Nothing announces this requirement's input; it has to be swept. */
        void polled();
    }
}
