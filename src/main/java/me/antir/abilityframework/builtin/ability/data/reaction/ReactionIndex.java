package me.antir.abilityframework.builtin.ability.data.reaction;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collection;
import java.util.List;

/**
 * The published table of compiled reactions, bucketed by signal id (dense, so an array index). Cause
 * is filtered per candidate instead, since cause indexes may not exist when reactions compile.
 * Replaced wholesale on reload, so readers see the whole old or the whole new table.
 */
public final class ReactionIndex
{
    private static final ReactionDef[][] EMPTY = new ReactionDef[0][];

    /** By signal id; a signal nothing answers has a null row. */
    private static volatile ReactionDef[][] bySignal = EMPTY;

    private ReactionIndex() {}

    /** Replaces the table. Load time only. Buckets are sorted by priority descending, stable. */
    public static void install(Collection<ReactionDef> defs)
    {
        int widest = 0;
        for (ReactionDef def : defs)
        {
            if (def != null && def.signalId() > widest) widest = def.signalId();
        }

        List<List<ReactionDef>> buckets = new ArrayList<>(widest + 1);
        for (int i = 0; i <= widest; i++) buckets.add(null);

        for (ReactionDef def : defs)
        {
            if (def == null || def.isEmpty() || def.signalId() < 0) continue;

            List<ReactionDef> bucket = buckets.get(def.signalId());
            if (bucket == null)
            {
                bucket = new ArrayList<>(2);
                buckets.set(def.signalId(), bucket);
            }
            bucket.add(def);
        }

        ReactionDef[][] table = new ReactionDef[widest + 1][];
        for (int signal = 0; signal <= widest; signal++)
        {
            List<ReactionDef> bucket = buckets.get(signal);
            if (bucket == null) continue;

            bucket.sort(Comparator.comparingInt(ReactionDef::priority).reversed());
            table[signal] = bucket.toArray(new ReactionDef[0]);
        }
        bySignal = table;
    }

    /** In priority order, or null when nothing is filed (the hot path's whole cost is the null check). */
    @Nullable
    public static ReactionDef[] forSignal(int signalId)
    {
        ReactionDef[][] snapshot = bySignal;
        return signalId >= 0 && signalId < snapshot.length ? snapshot[signalId] : null;
    }

    public static boolean answers(int signalId) {
        return forSignal(signalId) != null;
    }
}
