package me.antir.abilityframework.builtin.ability.api.events;

import com.hypixel.hytale.component.system.EcsEvent;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.program.Program;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * A cast is over: completed, released, interrupted, unpaid, or refused ({@link #reason()}). A gate
 * refusal carries {@link AbilityContext#END_REFUSED} and a null program. Never dispatched for a probe.
 */
public final class CastEnded extends EcsEvent
{
    private final int castId;
    @Nonnull
    private final AbilityKey key;
    @Nullable
    private final Program program;
    private final int reason;
    @Nullable
    private final String blocked;

    public CastEnded(int castId, @Nonnull AbilityKey key, @Nullable Program program,
                     int reason, @Nullable String blocked)
    {
        this.castId = castId;
        this.key = key;
        this.program = program;
        this.reason = reason;
        this.blocked = blocked;
    }

    /** The id {@link CastStarted} and {@link CastPhase} carried, or 0 for a cast that never started. */
    public int castId() {
        return this.castId;
    }

    @Nonnull
    public AbilityKey key() {
        return this.key;
    }

    @Nonnull
    public String abilityId() {
        return this.key.name();
    }

    @Nullable
    public Program program() {
        return this.program;
    }

    /** One of the {@code AbilityContext.END_*} constants. */
    public int reason() {
        return this.reason;
    }

    /** What refused it, e.g. {@code "Cursed Energy"}. */
    @Nullable
    public String blocked() {
        return this.blocked;
    }

    public boolean completed() {
        return this.reason == AbilityContext.END_COMPLETE;
    }

    @Override
    public String toString() {
        return "CastEnded{" + this.key + " #" + this.castId + ", reason " + this.reason
            + (this.blocked != null ? " (" + this.blocked + ")" : "") + "}";
    }
}
