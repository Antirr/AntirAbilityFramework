package me.antir.abilityframework.builtin.ability3.api.cast;

import javax.annotation.Nonnull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * The {@link CastHandler} registry — bucketed by phase and sorted ONCE at registration, so a press
 * walks a pre-sorted array and never sorts, filters or allocates.
 *
 * <p>Register through {@code AbilityRegistries.registerCastHandler}, which is where every other
 * framework extension point is declared; this is the storage behind it. Registration happens at
 * module load, single-threaded, and the buckets are read-only afterwards — the same lifetime and
 * the same discipline as {@code AbilityRegistries.ACTIONS}.
 *
 * <p>Nothing mutable per WALK lives here: the reusable event and the re-entrancy guard are on
 * {@link CastDispatch}, a per-world resource, because that is what the framework uses for state a
 * world's tick thread owns.
 */
public final class CastHandlers
{
    private static final CastHandler[] NONE = new CastHandler[0];
    private static final CastHandler[][] BY_PHASE = new CastHandler[CastPhase.values().length][];

    static
    {
        Arrays.fill(BY_PHASE, NONE);
    }

    private CastHandlers() {}

    /** Registers a handler. The buckets re-sort HERE, never on the press path. */
    public static synchronized void register(@Nonnull CastHandler handler)
    {
        int phase = handler.getPhase().ordinal();
        List<CastHandler> next = new ArrayList<>(List.of(BY_PHASE[phase]));
        next.add(handler);
        // Stable sort: equal orders keep registration order, which is the documented tie-break.
        next.sort(Comparator.comparingInt(CastHandler::getOrder));
        BY_PHASE[phase] = next.toArray(new CastHandler[0]);
    }

    public static synchronized void unregister(@Nonnull CastHandler handler)
    {
        int phase = handler.getPhase().ordinal();
        List<CastHandler> next = new ArrayList<>(List.of(BY_PHASE[phase]));
        if (next.remove(handler)) BY_PHASE[phase] = next.toArray(new CastHandler[0]);
    }

    /** Drops every handler (hot reload / test teardown). */
    public static synchronized void clear()
    {
        Arrays.fill(BY_PHASE, NONE);
    }

    /**
     * The handlers for one phase, in run order. Never null; empty is the common case and the
     * cast path checks it before doing any work.
     */
    @Nonnull
    public static CastHandler[] forPhase(@Nonnull CastPhase phase) {
        return BY_PHASE[phase.ordinal()];
    }

    public static boolean isEmpty(@Nonnull CastPhase phase) {
        return BY_PHASE[phase.ordinal()].length == 0;
    }
}
