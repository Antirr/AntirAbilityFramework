package me.antir.abilityframework.builtin.ability7.compile;

import me.antir.abilityframework.builtin.ability7.core.progression.XpKinds;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.runtime.Hook;

import javax.annotation.Nullable;

/**
 * An ability's {@code Progression} block, compiled. Every ability has one: with no block it is the
 * config's curve, no taps, no hooks and the config's notices.
 *
 * <pre>
 * "Progression": {
 *   "XpToNext": "40 + 30 * Level",
 *   "Experience": { "Activate": 2, "Dealt": "Hit.Amount * 0.2", "Killed": 15, "Witnessed": 5 },
 *   "OnLevelUp": [ { "If": "Level == 5" }, { "Chat": "Your Blue can now pull blocks." } ],
 *   "OnLearned": [ ... ],
 *   "Notify": { "Experience": "Toast", "LevelUp": ["Title", "Chat"], "Learned": false }
 * }
 * </pre>
 */
public final class CompiledProgression
{
    /** Experience from {@code Level} to {@code Level + 1}; read at the level being climbed from. */
    public final Expr xpToNext;
    /** Per {@link XpKinds} kind: the amount paid, or null when the ability does not earn from it. */
    private final Expr[] taps;
    /** Once per level gained, with {@code Level} = the level reached. */
    public final Hook onLevelUp;
    /** Once, when the ability is first learned (not on a rejoin, which loads it). */
    public final Hook onLearned;
    /** Notice channel masks ({@code ProgressNotices}); -1 = the config's. */
    public final int notifyXp, notifyLevelUp, notifyLearned;

    /**
     * {@code "Shares": [ { "On": "Dealt", "Amount": 5, "To": "Limitless" } ]}: experience the same moment pays
     * somewhere else as well, another ability by id or a host's track (a technique). Paid even once this
     * ability is at its cap. {@code "On": "LevelUp"} pays once per level this ability gains, with
     * {@code Level} = the level reached.
     */
    public record Share(int kind, Expr amount, String to)
    {
        /** The kind of a share paid on this ability's own level up, outside {@code XpKinds}. */
        public static final int LEVEL_UP = -2;
    }

    private Share[] shares = new Share[0];

    CompiledProgression(Expr xpToNext, Expr[] taps, Hook onLevelUp, Hook onLearned, int notifyXp, int notifyLevelUp, int notifyLearned)
    {
        this.xpToNext = xpToNext;
        this.taps = taps;
        this.onLevelUp = onLevelUp;
        this.onLearned = onLearned;
        this.notifyXp = notifyXp;
        this.notifyLevelUp = notifyLevelUp;
        this.notifyLearned = notifyLearned;
    }

    CompiledProgression withShares(Share[] shares)
    {
        this.shares = shares;
        return this;
    }

    @Nullable
    public Expr tap(int kind) {
        return taps[kind];
    }

    public Share[] shares() {
        return shares;
    }

    /** Whether the moment pays anything at all: this ability's own tap, or a share. */
    public boolean earns(int kind)
    {
        if (taps[kind] != null) return true;
        for (Share s : shares)
        {
            if (s.kind() == kind) return true;
        }
        return false;
    }
}
