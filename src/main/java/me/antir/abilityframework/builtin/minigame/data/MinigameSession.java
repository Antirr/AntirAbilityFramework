package me.antir.abilityframework.builtin.minigame.data;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.minigame.MinigameModule;
import me.antir.abilityframework.builtin.minigame.systems.MinigameDriverSystem;
import me.antir.abilityframework.builtin.minigame.systems.MinigameInputWatcher;

import javax.annotation.Nullable;
import java.util.Random;

/**
 * Transient per-player state for an in-progress timing minigame. Not persisted (a run is abandoned on
 * logout): registered with a plain factory, so a fresh session is always idle. Configured from a
 * {@link MinigameSpec} at {@link #start}, which pre-rolls each round's target centre, sweep length and
 * demanded key so the sequence is fixed for the run (and deterministic to replay/debug). Advanced by
 * {@link MinigameDriverSystem}; presses are recorded by {@link MinigameInputWatcher}.
 */
public final class MinigameSession implements Component<EntityStore>
{
    public enum Phase { IDLE, RUNNING }

    private Phase phase = Phase.IDLE;
    private String kind;
    private String title;
    private int rounds;
    private float acceptHalf;

    // Pre-rolled per-round schedule (length == rounds).
    private float[] centers = new float[0];
    private int[] sweeps = new int[0];
    private MinigameInput[] required = new MinigameInput[0];

    // Live progress.
    private int round;
    private int roundTicks;
    private float indicator;      // 0..1 sweep position of the current round
    private int hits;

    // Set by MinigameInputWatcher (world thread), consumed by the driver. null = no press pending.
    @Nullable
    private MinigameInput pending;

    public static ComponentType<EntityStore, MinigameSession> getComponentType() {
        return MinigameModule.getMinigameSessionType();
    }

    public MinigameSession() {}

    /** Configures and starts a run, rolling the per-round schedule from {@code spec}. */
    public void start(MinigameSpec spec, Random rng)
    {
        this.phase = Phase.RUNNING;
        this.kind = spec.kind;
        this.title = spec.title;
        this.rounds = spec.rounds;
        this.acceptHalf = spec.acceptHalf;

        this.centers = new float[rounds];
        this.sweeps = new int[rounds];
        this.required = new MinigameInput[rounds];
        float centerSpan = spec.maxCenter - spec.minCenter;
        int sweepSpan = spec.maxSweepTicks - spec.minSweepTicks;
        for (int i = 0; i < rounds; i++)
        {
            centers[i] = spec.minCenter + (centerSpan <= 0f ? 0f : rng.nextFloat() * centerSpan);
            sweeps[i] = spec.minSweepTicks + (sweepSpan <= 0 ? 0 : rng.nextInt(sweepSpan + 1));
            required[i] = spec.inputPool[rng.nextInt(spec.inputPool.length)];
        }

        this.round = 0;
        this.roundTicks = 0;
        this.indicator = 0.0f;
        this.hits = 0;
        this.pending = null;
    }

    public void stop()
    {
        this.phase = Phase.IDLE;
        this.pending = null;
    }

    public boolean isRunning() { return phase == Phase.RUNNING; }

    // ── Per-round state ──────────────────────────────────────────────────────

    public String getKind() { return kind; }
    public String getTitle() { return title; }
    public int getRounds() { return rounds; }
    public int getRound() { return round; }
    public int getHits() { return hits; }
    public float getIndicator() { return indicator; }
    public float getAcceptHalf() { return acceptHalf; }

    /** Target-band centre (0..1) for the current round. */
    public float getCenter() { return round < centers.length ? centers[round] : 0.5f; }

    /** The key this round demands. */
    public MinigameInput getRequired() { return round < required.length ? required[round] : MinigameInput.ABILITY1; }

    private int getSweepTicks() { return round < sweeps.length ? Math.max(1, sweeps[round]) : 1; }

    /** Advances the sweep one tick; returns the new indicator (0..1). */
    public float tickSweep()
    {
        roundTicks++;
        indicator = Math.min(1.0f, roundTicks / (float) getSweepTicks());
        return indicator;
    }

    /** Records a hit if {@code input} matches this round's key inside the accept window. */
    public boolean judge(MinigameInput input)
    {
        boolean rightKey = input == getRequired();
        boolean inWindow = Math.abs(indicator - getCenter()) <= acceptHalf;
        if (rightKey && inWindow) { hits++; return true; }
        return false;
    }

    public void nextRound()
    {
        round++;
        roundTicks = 0;
        indicator = 0.0f;
    }

    public boolean isComplete() { return round >= rounds; }

    // ── Press channel (watcher → driver) ─────────────────────────────────────

    public void recordPress(MinigameInput input) { this.pending = input; }

    @Nullable
    public MinigameInput consumePress()
    {
        MinigameInput was = pending;
        pending = null;
        return was;
    }

    @Nullable
    @Override
    public Component<EntityStore> clone()
    {
        // Run state is not carried across clones/saves — a fresh idle session.
        return new MinigameSession();
    }
}
