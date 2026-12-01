package me.antir.abilityframework.builtin.minigame.data;

/**
 * The outcome of a completed timing-minigame run, handed to the {@link MinigameHandler}. {@code hits}
 * counts rounds where the player pressed the demanded key inside its accept window; {@code fraction}
 * is {@code hits/rounds} for convenience.
 */
public record MinigameResult(int hits, int rounds)
{
    public float fraction()
    {
        return rounds <= 0 ? 0f : (float) hits / rounds;
    }
}
