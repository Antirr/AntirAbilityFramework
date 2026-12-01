package me.antir.abilityframework.builtin.ability.data.unlock;

import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import java.util.ArrayList;
import java.util.List;

/**
 * Which gates care about which signal, so a raise re-tests only the gates that named what changed.
 * Indexed by interned signal id and replaced wholesale on reload; signal ids are append-only, so ids
 * cached before a reload stay valid.
 */
public final class Unlocks
{
    /**
     * One gated thing: an ability, or one move of one.
     *
     * @param key        the ability (matches {@code LearnedAbility.key()})
     * @param moveIndex  the move's declaration index, or {@link #ABILITY} for the ability itself
     * @param selfSignal this ability's own signal id, cached for cascading
     */
    public record Gated(AbilityKey key, int moveIndex, UnlockGate gate, int selfSignal)
    {
        public Gated(AbilityKey key, int moveIndex, UnlockGate gate) {
            this(key, moveIndex, gate, Signals.intern(Signals.ability(key.name())));
        }

        public String abilityId() {
            return this.key.name();
        }

        public boolean isAbility() {
            return this.moveIndex == ABILITY;
        }
    }

    /** {@link Gated#moveIndex} for a gate on the ability itself. */
    public static final int ABILITY = -1;

    private static final Gated[] NONE = new Gated[0];
    private static final Gated[][] NO_ROWS = new Gated[0][];

    private static volatile Gated[][] bySignal = NO_ROWS;
    private static volatile Gated[] polled = NONE;

    private Unlocks() {}

    /** Replaces the whole table. Load time only. Count then fill, so each row is exact-length. */
    public static void install(List<Gated> gated)
    {
        if (gated == null || gated.isEmpty())
        {
            bySignal = NO_ROWS;
            polled = NONE;
            return;
        }

        int width = 0;
        int polledCount = 0;
        for (Gated entry : gated)
        {
            for (int signal : entry.gate().signals())
                width = Math.max(width, signal + 1);
            if (entry.gate().isPolled()) polledCount++;
        }

        int[] counts = new int[width];
        for (Gated entry : gated)
        {
            for (int signal : entry.gate().signals())
                counts[signal]++;
        }

        Gated[][] table = new Gated[width][];
        for (int i = 0; i < width; i++)
            table[i] = counts[i] == 0 ? NONE : new Gated[counts[i]];

        int[] at = new int[width];
        Gated[] sweep = polledCount == 0 ? NONE : new Gated[polledCount];
        int sweepAt = 0;
        for (Gated entry : gated)
        {
            for (int signal : entry.gate().signals())
                table[signal][at[signal]++] = entry;
            if (entry.gate().isPolled()) sweep[sweepAt++] = entry;
        }

        bySignal = table;
        polled = sweep;
    }

    /** The gates woken by a signal. Never null. The hot read on every raise. */
    public static Gated[] watching(int signalId)
    {
        Gated[][] snapshot = bySignal;
        return signalId >= 0 && signalId < snapshot.length ? snapshot[signalId] : NONE;
    }

    public static boolean isWatched(int signalId) {
        return watching(signalId).length != 0;
    }

    /** Gates with no signal that must be swept. When empty the sweep system leaves the tick. */
    public static Gated[] polled() {
        return polled;
    }

    /** Whether nothing in the loaded content gates anything. */
    public static boolean isEmpty()
    {
        return bySignal.length == 0 && polled.length == 0;
    }

    /** Gates that watch nothing and are not polled, so can never open. */
    public static List<Gated> unreachable(List<Gated> gated)
    {
        List<Gated> stuck = new ArrayList<>(0);
        for (Gated entry : gated)
        {
            UnlockGate gate = entry.gate();
            if (!gate.isOpen() && gate.signals().length == 0 && !gate.isPolled()) stuck.add(entry);
        }
        return stuck;
    }
}
