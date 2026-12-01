package me.antir.abilityframework.builtin.minigame.data;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.minigame.systems.MinigameDriverSystem;

import javax.annotation.Nonnull;

/**
 * The domain hook a minigame resolves through. Register one per {@link MinigameSpec#kind} via
 * {@link MinigameRegistry#register}. {@link MinigameDriverSystem} calls {@link #onComplete} on the
 * world thread when the last round finishes, then shows the outcome's line on the HUD and either clears
 * it or — if the outcome {@link MinigameOutcome#chain chains} — starts the next run. The handler reads
 * whatever domain context it stashed elsewhere (e.g. SwordTaleOnline's BenchSession) to apply
 * success/failure — the generic engine only knows rounds and hits.
 */
public interface MinigameHandler
{
    /**
     * Resolve a completed run. Runs DURING the driver's tick, so the store is processing: component/data
     * reads and writes via {@code store} are fine, but any STRUCTURAL entity op (spawn/despawn) must go
     * through {@code commandBuffer} — a direct store method throws "Store is processing".
     *
     * @return the {@link MinigameOutcome} — a HUD result line and, optionally, the next run to chain.
     */
    @Nonnull
    MinigameOutcome onComplete(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store,
                               @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull MinigameResult result);
}
