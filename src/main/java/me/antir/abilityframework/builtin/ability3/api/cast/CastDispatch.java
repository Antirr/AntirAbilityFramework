package me.antir.abilityframework.builtin.ability3.api.cast;

import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Resource;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

import javax.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Runs the {@link CastHandler} phases — the per-world half of the seam, beside
 * {@code AbilityContextPool} and {@code RunnerService} and for the same reason: worlds tick on
 * their own thread, so one reusable attempt and one re-entrancy set per world need no
 * synchronization and no thread-local bookkeeping to leak.
 *
 * <p>The handler LIST is process-wide ({@link CastHandlers}, registered at module load); what
 * lives here is only the state of a walk in progress.
 */
public class CastDispatch implements Resource<EntityStore>
{
    /**
     * One attempt PER WALK DEPTH, reused across walks at that depth and never retained — read the
     * verdict out of it immediately.
     *
     * <p>Not a single instance, because walks nest: a handler that casts (a PRECHECK policy that
     * fires a counter-ability, an END handler re-casting on an interrupt) runs a whole inner walk
     * inside {@code handle}, and a shared attempt would come back rebound to the inner cast — so the
     * outer funnel would read the INNER walk's verdict and program. The {@code walking} guard does
     * not cover this: it is keyed by cast id, and the inner cast is a different cast (probe walks
     * pass 0 and are not tracked at all).
     *
     * <p>Grows to the deepest nesting ever seen on this world and stops — one or two in practice.
     */
    private final List<CastAttempt> attempts = new ArrayList<>();
    /** Current walk depth; indexes {@link #attempts}. */
    private int depth;
    /**
     * Casts whose phase walk is on the stack. A PRECHECK handler that casts, or an END handler
     * that re-casts on an interrupt, would otherwise re-enter the same phase inside itself
     * forever; result-filtering does not catch it, because every step of that loop is a
     * legitimate cast.
     */
    private final LongOpenHashSet walking = new LongOpenHashSet();

    public static ResourceType<EntityStore, CastDispatch> getResourceType() {
        return AbilitiesModule.castDispatchType();
    }

    /**
     * Runs one phase.
     *
     * <p>Returns the WALKED attempt, not only a veto: a handler may also substitute the program
     * ({@link CastAttempt#useProgram}), so the funnel has to read the attempt back even when the
     * phase passed. Callers test {@link CastAttempt#isFailed()} for the veto and
     * {@link CastAttempt#program()} for what to cast. Reused and not retained — read both out
     * before doing anything else, exactly as the field's own doc says.
     *
     * @param castId the cast's identity for the re-entrancy guard; 0 on the read-only probe
     *               paths, which have no identity and cannot re-enter
     * @return the walked attempt, or null when NOTHING ran — no handler registered for the phase,
     * or this cast is already inside a walk of it — in which case the caller keeps what it had
     */
    @Nullable
    public CastAttempt run(CastPhase phase, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                         Ref<EntityStore> caster, @Nullable AbilityContext context, AbilityProgram program,
                         @Nullable AbilityProgram.Move move, long castId)
    {
        CastHandler[] handlers = CastHandlers.forPhase(phase);
        if (handlers.length == 0) return null;
        if (castId != 0L && !walking.add(castId)) return null;
        int at = depth++;
        try
        {
            while (attempts.size() <= at) attempts.add(new CastAttempt());
            CastAttempt bound = attempts.get(at).bind(store, commandBuffer, caster, context, program, move, phase);
            // Read the archetype through the COMMAND BUFFER, not the store: a component added
            // earlier this tick is invisible to the store until the buffer is consumed, so a
            // store-side test would silently skip a handler whose component was attached by the
            // very press that led here. Resolved lazily — most phases have no filtered handler.
            Archetype<EntityStore> archetype = null;
            for (CastHandler handler : handlers)
            {
                Query<EntityStore> query = handler.getQuery();
                if (query != null)
                {
                    if (archetype == null) archetype = commandBuffer.getArchetype(caster);
                    if (archetype == null || !query.test(archetype)) continue;
                }
                handler.handle(bound);
                if (bound.isFailed()) return bound;
            }
            return bound;
        }
        finally
        {
            depth--;
            if (castId != 0L) walking.remove(castId);
        }
    }

    @Override
    public Resource<EntityStore> clone() {
        return new CastDispatch();
    }
}
