package me.antir.abilityframework.builtin.ability3.data;

import com.hypixel.hytale.component.Resource;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;

import java.util.ArrayDeque;

/**
 * Per-world context pool + cast id source. Worlds tick on their own thread, so no
 * synchronization is needed.
 */
public class AbilityContextPool implements Resource<EntityStore>
{
    private final ArrayDeque<AbilityContext> pool = new ArrayDeque<>();
    private long nextCastId = 1;

    /**
     * Failure handlers currently on the stack, by cast id — the re-entrancy guard
     * (cast-lifecycle-refactor step 8). An {@code OnFail} that casts, and whose cast fails, would
     * otherwise run {@code OnFail} again and again until the stack gave out; result-filtering
     * alone does not catch it, because every step of that loop is a genuine failure.
     *
     * <p>Keyed by cast id rather than a plain depth counter so a handler may still cast something
     * ELSE that fails and reports properly — only the same cast re-entering itself is refused.
     * Per-world like the pool: worlds tick on their own thread, so no synchronization.
     */
    private final it.unimi.dsi.fastutil.longs.LongOpenHashSet failureHandlers =
        new it.unimi.dsi.fastutil.longs.LongOpenHashSet();

    /** @return false when this cast's failure handler is already running — the caller must skip. */
    public boolean enterFailureHandler(long castId) {
        return failureHandlers.add(castId);
    }

    public void exitFailureHandler(long castId) {
        failureHandlers.remove(castId);
    }

    public static ResourceType<EntityStore, AbilityContextPool> getResourceType() {
        return AbilitiesModule.contextPoolType();
    }

    public AbilityContext acquire()
    {
        AbilityContext ctx = pool.pollFirst();
        return ctx != null ? ctx : new AbilityContext();
    }

    public void release(AbilityContext ctx)
    {
        ctx.reset();
        pool.addFirst(ctx);
    }

    public long nextCastId() {
        return nextCastId++;
    }

    @Override
    public Resource<EntityStore> clone() {
        return new AbilityContextPool();
    }
}
