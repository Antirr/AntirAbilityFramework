package me.antir.abilityframework.builtin.minigame.data;

import me.antir.abilityframework.builtin.minigame.api.MinigameApi;

import javax.annotation.Nonnull;

/**
 * Immutable configuration for one timing-minigame run. Built by the caller (e.g. the SwordTaleOnline
 * bench) and handed to {@link MinigameApi#start}; the per-round randomness (target position, sweep
 * speed, which key is required) is rolled from this at start time by {@link MinigameSession}.
 *
 * <p>The result — how many rounds were hit — is delivered to the {@link MinigameHandler} registered
 * under {@link #kind}. Reuse the same engine for any "make a thing" minigame by registering a different
 * handler and passing a different spec.
 */
public final class MinigameSpec
{
    /** Registry key selecting which {@link MinigameHandler} resolves the completed run. */
    @Nonnull public final String kind;
    /** HUD title line (e.g. {@code "Enhancing Sharpness"}). */
    @Nonnull public final String title;
    public final int rounds;

    /** Sweep length in ticks is rolled per round in {@code [minSweepTicks, maxSweepTicks]} (randomised timing). */
    public final int minSweepTicks;
    public final int maxSweepTicks;

    /** Target-band centre is rolled per round in {@code [minCenter, maxCenter]} (0..1 along the track). */
    public final float minCenter;
    public final float maxCenter;

    /** Half-width of the accept window (0..0.5); the visible band spans {@code centre ± acceptHalf}. */
    public final float acceptHalf;

    /** The pool of keys a round may demand. Each round picks one; only that key (pressed in-window) scores. */
    @Nonnull public final MinigameInput[] inputPool;

    private MinigameSpec(Builder b)
    {
        this.kind = b.kind;
        this.title = b.title;
        this.rounds = Math.max(1, b.rounds);
        this.minSweepTicks = Math.max(4, b.minSweepTicks);
        this.maxSweepTicks = Math.max(this.minSweepTicks, b.maxSweepTicks);
        this.minCenter = clamp01(b.minCenter);
        this.maxCenter = Math.max(this.minCenter, clamp01(b.maxCenter));
        this.acceptHalf = Math.max(0.01f, Math.min(0.45f, b.acceptHalf));
        this.inputPool = (b.inputPool == null || b.inputPool.length == 0) ? MinigameInput.VALUES : b.inputPool;
    }

    private static float clamp01(float v) { return v < 0f ? 0f : Math.min(1f, v); }

    public static Builder builder(@Nonnull String kind, @Nonnull String title)
    {
        return new Builder(kind, title);
    }

    public static final class Builder
    {
        private final String kind;
        private String title;
        private int rounds = 10;
        private int minSweepTicks = 20;
        private int maxSweepTicks = 32;
        private float minCenter = 0.30f;
        private float maxCenter = 0.70f;
        private float acceptHalf = 0.08f;
        private MinigameInput[] inputPool = MinigameInput.VALUES;

        private Builder(String kind, String title) { this.kind = kind; this.title = title; }

        public Builder title(String title) { this.title = title; return this; }
        public Builder rounds(int rounds) { this.rounds = rounds; return this; }
        public Builder sweepTicks(int min, int max) { this.minSweepTicks = min; this.maxSweepTicks = max; return this; }
        public Builder center(float min, float max) { this.minCenter = min; this.maxCenter = max; return this; }
        public Builder acceptHalf(float half) { this.acceptHalf = half; return this; }
        public Builder inputPool(MinigameInput... pool) { this.inputPool = pool; return this; }

        public MinigameSpec build() { return new MinigameSpec(this); }
    }
}
