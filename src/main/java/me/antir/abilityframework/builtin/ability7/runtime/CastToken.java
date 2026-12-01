package me.antir.abilityframework.builtin.ability7.runtime;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nullable;

/**
 * One cast and everything it set going, as one object they all hold: the lane that ran it and every
 * entity it spawned (and each of those spawns in turn). Two things live here.
 *
 * <ul>
 *     <li><b>The kill switch.</b> {@link Casts#dispel} sets {@link #killed}; the lane ends at once and each
 *     entity ends on its next lifecycle tick, whoever owns it by then. Nothing has to find them.</li>
 *     <li><b>The count of parts still running.</b> The lane and each adopted entity join; each leaves as
 *     it ends. The last to leave runs the move's {@code OnSettled}: the cast is over, not only its move
 *     (a domain's move ends at the expansion; the domain ends when it collapses).</li>
 * </ul>
 *
 * Session-only, like the lane and the entities that hold it.
 */
public final class CastToken
{
    public final Ref<EntityStore> caster;
    public final int castId;
    /** The ability (asset index) and move that cast it; the slot may have moved by the time it settles. */
    public final int abilityIndex;
    public final int move;
    /** The casting ability's labels (parents included), which {@code Dispel} filters on. */
    public final long labelMask;
    @Nullable
    private EndReason killed;
    private int live;
    private boolean settled;

    public CastToken(Ref<EntityStore> caster, int castId, int abilityIndex, int move, long labelMask)
    {
        this.caster = caster;
        this.castId = castId;
        this.abilityIndex = abilityIndex;
        this.move = move;
        this.labelMask = labelMask;
    }

    /** Why it was dispelled, or null while it may run. */
    @Nullable
    public EndReason killed() {
        return killed;
    }

    /** The first reason sticks. @return true when this call killed it */
    boolean kill(EndReason reason)
    {
        if (killed != null) return false;
        killed = reason;
        return true;
    }

    /**
     * @return false once the cast has settled: a part started after that (an op after {@code End} in the same
     * hook, a late seize) does not count and cannot settle it a second time
     */
    boolean join()
    {
        if (settled) return false;
        live++;
        return true;
    }

    /** @return true when that was the last part running: the cast has settled (once) */
    boolean leave()
    {
        if (settled || live <= 0) return false;
        if (--live > 0) return false;
        settled = true;
        return true;
    }

    public int live() {
        return live;
    }
}
