package me.antir.abilityframework.builtin.minigame.data;

import javax.annotation.Nullable;

/**
 * What a {@link MinigameHandler} returns when a run completes: a result line to flash on the HUD, and —
 * optionally — the {@link MinigameSpec} for ANOTHER run to start automatically after the result lingers.
 * That chaining is how a caller runs a sequence back-to-back (e.g. the bench's "prepare N enhancements":
 * each attempt resolves, shows its result, then the next begins without re-opening the menu).
 */
public final class MinigameOutcome
{
    @Nullable public final String line;
    @Nullable public final MinigameSpec next;

    private MinigameOutcome(@Nullable String line, @Nullable MinigameSpec next)
    {
        this.line = line;
        this.next = next;
    }

    /** Terminal: show {@code line} (nullable) then clear the HUD. */
    public static MinigameOutcome done(@Nullable String line)
    {
        return new MinigameOutcome(line, null);
    }

    /** Show {@code line} then, after the result-hold, start {@code next} on the same HUD. */
    public static MinigameOutcome chain(@Nullable String line, MinigameSpec next)
    {
        return new MinigameOutcome(line, next);
    }
}
