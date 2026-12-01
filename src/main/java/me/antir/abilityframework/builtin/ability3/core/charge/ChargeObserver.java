package me.antir.abilityframework.builtin.ability3.core.charge;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.combat.block.GuardModifier;

import javax.annotation.Nonnull;

/**
 * A host mod's window onto a live hold-to-charge press — the seam a charge HUD hangs off, modelled
 * on {@link GuardModifier}. Register with
 * {@link ChargeObservers#register}; with nothing registered the framework's charge path is exactly
 * what it was, so this is invisible until a host mod opts in.
 *
 * <p>{@link #onChargeTick} fires every tick the input is held (starting with the press itself), and
 * {@link #onChargeEnd} fires ONCE when the hold stops for any reason — released, cancelled, auto-cast
 * at full, or torn down by an item swap or death. That pairing is the contract that matters: an
 * observer may show something on tick and is guaranteed the call that takes it away again, so a
 * readout can never outlive the press that raised it. It fires BEFORE the release cast runs, so a
 * cast that then fizzles has already had its charge readout dismissed.
 *
 * <p>The end call is still best-effort against a client that simply stops sending — an observer that
 * puts something on screen should also expire it after a few quiet ticks.
 *
 * <p>Called from inside the cast interactions' tick, so implementations get the tick's
 * {@link CommandBuffer} and must not reach around it into the store for anything another system may
 * have queued a change to this tick.
 */
public interface ChargeObserver
{
    /** One tick of a live hold; see {@link ChargeProgress} for what the numbers mean. */
    void onChargeTick(@Nonnull ChargeProgress progress);

    /**
     * The hold on {@code ordinal} has ended (release, cancel, auto-cast, or teardown). Called even
     * when no {@link #onChargeTick} preceded it, so implementations must tolerate an end for a hold
     * they never saw start.
     */
    void onChargeEnd(@Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                     @Nonnull Ref<EntityStore> caster, int ordinal);
}
