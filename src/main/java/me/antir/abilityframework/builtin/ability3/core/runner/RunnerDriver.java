package me.antir.abilityframework.builtin.ability3.core.runner;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.runtime.Runners;

/**
 * The behavior of a live {@link Runner} (moves-runners-dispatch design 4.1). Implemented
 * by the suspension ACTIONS themselves (Channel/Windup...) and by the timeline driver —
 * compiled flyweights holding their own child ActionLists, so the runner carries only
 * dynamic state and a pointer back to its driver. One virtual call per wake.
 *
 * <p>During {@code complete}/{@code interrupt} the runner is STILL in its owner's
 * {@link Runners} but flagged ENDING (the lane
 * algebra and occupancy queries treat it as gone), so continuations may start new
 * runners on the logically-freed lane. A {@code complete} that returns false has
 * TRANSITIONED the runner in place (windup became channel became recovery) — it stays,
 * keeping its lane with no remove/re-add churn.
 */
public interface RunnerDriver
{
    /**
     * Normal end: duration elapsed, held input released, EndCast(Complete), upkeep ran
     * dry. Runs cleanup AND the continuation (a channel's OnEnd + payload).
     *
     * @return true when the runner is DONE (remove, cascade, release); false when it
     * transitioned in place and stays live.
     */
    boolean complete(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> owner, Runner runner);

    /**
     * Hard stop: damage interrupt, lane-algebra Stop, owner despawn, EndCast(drop).
     * Cleanup only — a channel runs OnEnd, nothing else fires. Always terminal.
     */
    void interrupt(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> owner, Runner runner);

    /** Channel pulse ({@code nextPulseTick} reached). The runner is still live here. */
    default void pulse(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> owner, Runner runner) {}
}
