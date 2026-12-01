package me.antir.abilityframework.builtin.ability3.core;

import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

/**
 * A store-direct delayed op on the global timing wheel — the cheap sibling of {@link WheelTask}.
 * It receives the {@link Store} but NO {@link com.hypixel.hytale.component.CommandBuffer}, and is
 * drained inline by the scheduler's {@code TickingSystem} rather than bounced through a world
 * event (design doc 6.3; mirrors Hytale's own TriggerVolume ticking).
 *
 * <p>Legal because a {@code TickingSystem} runs single-threaded in the tick's exclusive phase, so
 * direct {@code store.*} calls are safe. That includes the public self-flushing structural ops
 * ({@code store.addEntity}, {@code store.removeEntity}, {@code store.ensureComponent}, …): each
 * one manages its own transient buffer. Prefer this over {@link WheelTask} unless you are doing a
 * large batch of structural changes that genuinely benefits from one shared, deferred CommandBuffer.
 */
@FunctionalInterface
public interface StoreTask
{
    void run(Store<EntityStore> store, long tick);
}
