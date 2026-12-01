package me.antir.abilityframework.builtin.ability.api.events;

import com.hypixel.hytale.component.system.EcsEvent;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.data.program.Program;

import javax.annotation.Nonnull;

/**
 * A running cast parked on an instruction (windup, charge, channel). Dispatched on transitions only,
 * never per tick and never for a probe; per-tick readers use {@code AbilitySystems.PARKED_QUERY}.
 * Compare the name with {@link AbilityCast.Duration#tag(String)}, which interns the authored spelling.
 */
public final class CastPhase extends EcsEvent
{
    private final int castId;
    @Nonnull
    private final AbilityKey key;
    @Nonnull
    private final Program program;
    private final int pc;
    private final int tag;

    public CastPhase(int castId, @Nonnull AbilityKey key, @Nonnull Program program, int pc, int tag)
    {
        this.castId = castId;
        this.key = key;
        this.program = program;
        this.pc = pc;
        this.tag = tag;
    }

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

    @Nonnull
    public Program program() {
        return this.program;
    }

    /** Stable for the life of a compile, meaningless across a reload. */
    public int pc() {
        return this.pc;
    }

    /** Interned instruction name, or {@link AbilityCast.Duration#NO_TAG} when unnamed. */
    public int tag() {
        return this.tag;
    }

    /** {@code phase.is(AbilityCast.Duration.tag("Windup"))}. */
    public boolean is(int tagId) {
        return this.tag != AbilityCast.Duration.NO_TAG && this.tag == tagId;
    }

    @Override
    public String toString() {
        return "CastPhase{" + this.key + " #" + this.castId + " at pc " + this.pc + "}";
    }
}
