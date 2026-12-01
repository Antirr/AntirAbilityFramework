package me.antir.abilityframework.builtin.ability.data.values;

import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;

import javax.annotation.Nullable;

/**
 * A {@link ValueLink} for matchers compiled outside an ability file (commands, saves, host projects).
 * Move names resolve through the published {@link ProgramRegistry}. Only the first error is kept; the
 * caller decides what a null from {@link FieldMatcher#compile} means.
 */
public final class ProgramLink implements ValueLink
{
    private final String what;

    @Nullable
    private String firstError;

    public ProgramLink(String what) {
        this.what = what != null ? what : "";
    }

    @Override
    public void error(String message)
    {
        if (this.firstError == null) this.firstError = message;
    }

    /** -1 for an unknown ability, so a stale save fails rather than attaching to move 0. */
    @Override
    public int moveIndex(String abilityId, String moveName)
    {
        ProgramRegistry.Compiled compiled = ProgramRegistry.of(abilityId);
        return compiled == null ? -1 : compiled.indexOf(moveName);
    }

    public String firstError() {
        return this.firstError != null ? this.firstError : this.what + ": no error recorded";
    }
}
