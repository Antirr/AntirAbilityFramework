package me.antir.abilityframework.builtin.minigame.systems;

import me.antir.abilityframework.AbilityFrameworkPlugin;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.minigame.api.MinigameApi;
import me.antir.abilityframework.builtin.minigame.data.*;
import me.antir.abilityframework.builtin.minigame.ui.MinigameHud;

import javax.annotation.Nonnull;
import java.util.concurrent.TimeUnit;

/**
 * Drives every running {@link MinigameSession}: sweeps the HUD bar each tick, judges a press (recorded
 * by {@link MinigameInputWatcher}) against the round's centred window AND demanded key, advances the
 * rounds, then hands the finished run to its {@link MinigameHandler} (looked up by kind) — which applies
 * the domain outcome and returns a line to flash before the HUD clears. Replaces the per-minigame tick
 * systems content plugins used to write by hand.
 */
public final class MinigameDriverSystem extends EntityTickingSystem<EntityStore>
{
    private static final Query<EntityStore> QUERY =
            Query.and(MinigameSession.getComponentType(), PlayerRef.getComponentType());

    /** How long the result line lingers on the HUD before it clears. */
    private static final long RESULT_HOLD_MS = 2600;

    @Nonnull
    @Override
    public Query<EntityStore> getQuery()
    {
        return QUERY;
    }

    @Override
    public void tick(float deltaTime, int index, @Nonnull ArchetypeChunk<EntityStore> chunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        MinigameSession session = chunk.getComponent(index, MinigameSession.getComponentType());
        if (session == null || !session.isRunning()) return;

        Ref<EntityStore> ref = chunk.getReferenceTo(index);
        PlayerRef playerRef = store.getComponent(ref, PlayerRef.getComponentType());

        session.tickSweep();

        boolean roundEnded = false;
        boolean hit = false;
        MinigameInput press = session.consumePress();
        if (press != null)
        {
            hit = session.judge(press);  // scores only if right key AND in window
            roundEnded = true;           // a press ends the round either way
        }
        else if (session.getIndicator() >= 1.0f)
        {
            roundEnded = true;           // missed the whole sweep
        }

        // Per-press feedback (persists showing the last round's result until the next one).
        if (roundEnded && playerRef != null) MinigameHud.feedback(playerRef, hit ? "Hit!" : "Miss!", hit);

        if (roundEnded) session.nextRound();

        if (playerRef != null)
            MinigameHud.push(playerRef, session.getTitle(), session.getIndicator(), session.getCenter(),
                    session.getAcceptHalf(), session.getRequired(), MinigameHud.status(session));

        if (session.isComplete()) resolve(ref, store, commandBuffer, session, playerRef);
    }

    private void resolve(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                         MinigameSession session, PlayerRef playerRef)
    {
        int hits = session.getHits();
        int rounds = session.getRounds();
        String kind = session.getKind();

        // Stop first so a late press / re-entry can't double-resolve.
        session.stop();
        if (playerRef != null) MinigameApi.markInactive(playerRef.getUuid());

        MinigameHandler handler = MinigameRegistry.get(kind);
        MinigameOutcome outcome = handler != null
                ? handler.onComplete(ref, store, commandBuffer, new MinigameResult(hits, rounds))
                : MinigameOutcome.done("Done.");
        if (outcome == null) outcome = MinigameOutcome.done(null);
        String resultText = outcome.line != null ? outcome.line : "Done.";

        if (playerRef != null)
        {
            // Show the result briefly, then either chain the next run or clear the HUD (world thread).
            MinigameHud.push(playerRef, "Result", 0.0f, -1f, -1f, null, resultText);
            MinigameHud.feedback(playerRef, "", false);
            final MinigameSpec next = outcome.next;
            AbilityFrameworkPlugin.get().getTaskRegistry().schedule(
                    () -> store.getExternalData().getWorld().execute(() ->
                    {
                        if (!ref.isValid()) return;
                        if (next != null)
                        {
                            MinigameApi.start(store, ref, playerRef, next);   // continue the queued sequence
                        }
                        else
                        {
                            Player p = store.getComponent(ref, Player.getComponentType());
                            if (p != null) MinigameHud.hide(p, playerRef);
                        }
                    }),
                    RESULT_HOLD_MS, TimeUnit.MILLISECONDS);
        }
    }
}
