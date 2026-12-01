package me.antir.abilityframework.builtin.ability3.combat.block;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nullable;

/**
 * The {@link BlockingProvider} backed by a live {@link GuardState}. Registered AHEAD of
 * {@link AbilityDataFlagBlockingProvider} because it answers with the guard's REAL cone rather
 * than {@code BlockState.DEFAULT} — so consumers that steer hits by block geometry (the ARCANE
 * hit-zone resolver forcing blocked hits onto a forearm) agree with what {@link GuardSystem}
 * actually mitigated, instead of falling back to their own configured default and disagreeing
 * with the damage numbers.
 *
 * <p>The flag provider stays registered behind this one for guards that only {@code SetFlag}
 * "Blocking" without raising a full guard.
 */
public final class GuardStateBlockingProvider implements BlockingProvider
{
    @Nullable
    @Override
    public BlockState query(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> victim)
    {
        if (victim == null || !victim.isValid()) return null;

        GuardState guard = accessor.getComponent(victim, GuardState.getComponentType());
        if (guard == null) return null;
        // No world tick on this seam — an expired guard is swept by GuardSystem on the next hit,
        // and reporting it blocking for that window is harmless (the cone still gates it).
        return new BlockState(guard.coneHalfAngleDeg);
    }
}
