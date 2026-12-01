package me.antir.abilityframework.builtin.ability3.core.cast;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * The action that installed a side-channel {@link Cast}, notified when it ends.
 *
 * <p>Deliberately NOT a driver: it has no {@code complete}/{@code interrupt}/{@code pulse}, so it
 * cannot decide what a cast does — the segment plan owns that, and this only learns that it
 * finished. It exists because a {@code Channel} action owns state OUTSIDE the cast that must be
 * unwound with it (its slot {@code Binds}, its restore record), and folding that into the segment
 * machine would mean the machine knowing what a bind is.
 */
public interface CastSource
{
    /**
     * Called once the install has taken its lane and BEFORE the opening segment is armed — the
     * window in which side state that must be up before {@code OnStart} runs (slot {@code Binds})
     * goes on.
     */
    default void onCastStarted(AbilityContext ctx,
                               Ref<EntityStore> owner, Cast cast) {}

    /**
     * Called on every terminal end, BEFORE the ending segment's {@code OnEnd} runs — so a
     * teardown that itself raises another persistent stance cannot have its fresh record wiped
     * by this cleanup.
     *
     * <p>Never called for an ABANDON: that is the owner unloading, and the whole point of
     * abandoning is that nothing is undone.
     */
    void onCastEnding(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                      Ref<EntityStore> owner, Cast cast, boolean complete);
}
