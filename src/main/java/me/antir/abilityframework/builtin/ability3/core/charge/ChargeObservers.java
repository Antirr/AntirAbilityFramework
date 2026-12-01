package me.antir.abilityframework.builtin.ability3.core.charge;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.combat.block.GuardModifiers;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Registry of {@link ChargeObserver}s, in the shape of
 * {@link GuardModifiers}: every observer runs, in
 * registration order. Copy-on-write — registration happens at plugin setup, dispatch happens per
 * held tick.
 *
 * <p>{@link #isEmpty()} is load-bearing rather than a micro-optimisation. The charge path only keeps
 * a hold scratch for moves that actually need one (live {@code OnTier} tiers, or {@code CastAtFull}),
 * and it starts keeping one for EVERY chargeable move once an observer exists. Guarding on this is
 * what makes that widening opt-in: with nothing registered the framework behaves exactly as it did.
 */
public final class ChargeObservers
{
    private static final List<ChargeObserver> OBSERVERS = new CopyOnWriteArrayList<>();

    private ChargeObservers() {}

    public static void register(@Nonnull ChargeObserver observer)
    {
        OBSERVERS.add(observer);
    }

    public static void unregister(@Nonnull ChargeObserver observer)
    {
        OBSERVERS.remove(observer);
    }

    /** True when nothing is registered — the charge path skips its whole feed when so. */
    public static boolean isEmpty() {
        return OBSERVERS.isEmpty();
    }

    public static void tick(@Nonnull ChargeProgress progress)
    {
        for (ChargeObserver observer : OBSERVERS)
            observer.onChargeTick(progress);
    }

    public static void end(@Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                           @Nonnull Ref<EntityStore> caster, int ordinal)
    {
        for (ChargeObserver observer : OBSERVERS)
            observer.onChargeEnd(store, commandBuffer, caster, ordinal);
    }
}
