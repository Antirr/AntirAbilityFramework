package me.antir.abilityframework.builtin.ability.api.events;

import com.hypixel.hytale.component.system.EcsEvent;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.data.program.Program;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * A cast passed every gate and ran; dispatched once on the caster, never for a probe. Not
 * cancellable: refuse in {@link CastRequest}. {@code castId} is repeated by {@link CastEnded} and
 * {@link CastPhase}.
 */
public final class CastStarted extends EcsEvent
{
    private final int castId;
    @Nonnull
    private final AbilityKey key;
    @Nonnull
    private final Program program;
    private final int level;
    private final int slot;
    private final boolean parked;

    public CastStarted(int castId, @Nonnull AbilityKey key, @Nonnull Program program,
                       int level, int slot, boolean parked)
    {
        this.castId = castId;
        this.key = key;
        this.program = program;
        this.level = level;
        this.slot = slot;
        this.parked = parked;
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

    public int level() {
        return this.level;
    }

    /** The input slot that raised it, or -1 for a triggered or scripted cast. */
    public int slot() {
        return this.slot;
    }

    /** False means the cast resolved inline and is already over when this arrives. */
    public boolean parked() {
        return this.parked;
    }

    @Override
    public String toString() {
        return "CastStarted{" + this.key + " #" + this.castId + (this.parked ? ", parked}" : "}");
    }
}
