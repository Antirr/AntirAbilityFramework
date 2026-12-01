package me.antir.abilityframework.builtin.ability.data.reaction;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.ValueOverridesComponent;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerSignal;
import me.antir.abilityframework.builtin.ability.data.marker.Marks;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.values.CastScratch;
import me.antir.abilityframework.builtin.ability.systems.AbilitySystems;

import javax.annotation.Nullable;

/**
 * Raises a signal on an entity: runs the marks' {@code When} blocks, then the reaction files. Both are
 * ordinary {@link Program}s sharing the in-flight {@link MarkerSignal.Signal}, which the raiser reads
 * back afterwards.
 *
 * <ul>
 * <li>Marks run first: a specific, placed effect (a parry window) must act before an ambient passive
 *     alters the number. Files are ordered by {@code Priority}.</li>
 * <li>A signal nobody answers costs one component lookup and one array index; nothing is built.</li>
 * </ul>
 */
public final class Reactions
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    /** Nesting limit for reaction files. Counted separately from {@link Marks}' own limit. */
    private static final int MAX_DEPTH = 4;

    /** Per-thread: worlds tick on their own threads. */
    private static final ThreadLocal<int[]> DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    private Reactions() {}

    /**
     * Cheap pre-check before building a signal. Over-approximates for files (ignores {@code Who} and
     * cause); the cause filter runs in {@link #raise}.
     */
    public static boolean listens(CommandBuffer<EntityStore> commands, @Nullable Ref<EntityStore> carrier,
                                  long tick, int tps, int signalId)
    {
        return ReactionIndex.answers(signalId) || Marks.listens(commands, carrier, tick, tps, signalId);
    }

    /**
     * @param causeIndex the hit's damage cause; negative for a non-hit signal (matches only files that
     *                   declared no cause)
     * @return true when at least one reaction ran
     */
    public static boolean raise(CommandBuffer<EntityStore> commands, @Nullable Ref<EntityStore> carrier,
                                long tick, int tps, MarkerSignal.Signal signal, int causeIndex)
    {
        if (carrier == null || !carrier.isValid()) return false;

        boolean ran = Marks.raise(commands, carrier, tick, tps, signal);
        return runFiles(commands, carrier, tick, tps, signal, causeIndex) || ran;
    }

    /** For a signal with no damage cause. */
    public static boolean raise(CommandBuffer<EntityStore> commands, @Nullable Ref<EntityStore> carrier,
                                long tick, int tps, MarkerSignal.Signal signal) {
        return raise(commands, carrier, tick, tps, signal, -1);
    }

    private static boolean runFiles(CommandBuffer<EntityStore> commands, Ref<EntityStore> carrier,
                                    long tick, int tps, MarkerSignal.Signal signal, int causeIndex)
    {
        ReactionDef[] candidates = ReactionIndex.forSignal(signal.id);
        if (candidates == null) return false;

        int[] depth = DEPTH.get();
        if (depth[0] >= MAX_DEPTH)
        {
            LOGGER.atWarning().log("reaction: chain reached depth %d on signal '%s'; the rest is dropped."
                + " Two reactions are probably answering each other", MAX_DEPTH, MarkerSignal.nameOf(signal.id));
            return false;
        }

        boolean ran = false;
        depth[0]++;
        try
        {
            // A published, never-mutated snapshot: safe across a reload.
            for (ReactionDef def : candidates)
            {
                if (!def.coversCause(causeIndex)) continue;
                ran |= run(commands, carrier, def, tick, tps, signal);
            }
        }
        finally
        {
            depth[0]--;
        }
        return ran;
    }

    /**
     * Runs one reaction as an ordinary cast: caster is the signal's carrier, target is the other side.
     * Always level 1 (a reaction file belongs to no ability).
     *
     * @return true when it ran to completion rather than being stopped by a guard
     */
    private static boolean run(CommandBuffer<EntityStore> commands, Ref<EntityStore> carrier,
                               ReactionDef def, long tick, int tps, MarkerSignal.Signal signal)
    {
        Program reaction = def.program();

        AbilityCast cast = new AbilityCast();
        cast.program = reaction;
        cast.abilityId = reaction.abilityId();
        cast.moveIndex = -1;
        cast.level = 1;
        cast.slot = -1;
        cast.startTick = tick;
        cast.bindKeys(reaction.declaredKeys());
        cast.scratch = CastScratch.allocate(reaction.castValueCount());

        cast.duration.restart(cast.castId, tick);

        AbilityContext ctx = new AbilityContext(commands, carrier, cast,
            commands.getComponent(carrier, ValueOverridesComponent.getComponentType()), tick, tps);
        ctx.seedTarget(signal.other);
        ctx.withSignal(signal);

        CastScratch.fill(ctx, reaction.castValues(), tick);

        if (AbilitySystems.run(ctx, reaction, 0))
        {
            // The compiler should refuse parking instructions in a reaction; nothing would resume it.
            LOGGER.atWarning().log("reaction '%s': it parked, which a reaction cannot do; it is dropped",
                def.name());
            return false;
        }

        // Stopped means a Who or guard refused: not for this hit, not a failure.
        return !ctx.isStopped();
    }
}
