package me.antir.abilityframework.builtin.ability.api.combat;

import me.antir.abilityframework.builtin.ability.components.markers.combat.Guard;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Switch for routing the engine's own {@code Wielding} block into the ability pipeline. With no
 * policy installed, {@code NativeGuardSystem} does nothing and the engine block is untouched. With
 * one, every stock block raises a real {@link Guard} (arc, upkeep, signals, {@link GuardModifier}s).
 *
 * <p>Single-valued, unlike {@link GuardModifiers}: only one stance can go up. Vary it per defender
 * inside {@link NativeGuardPolicy#stance}.
 */
public final class NativeGuard
{
    private static volatile NativeGuardPolicy policy;

    private NativeGuard() {}

    /** Call from plugin setup. Installing again replaces. */
    public static void install(@Nonnull NativeGuardPolicy policy)
    {
        NativeGuard.policy = policy;
    }

    @Nullable
    public static NativeGuardPolicy policy() {
        return policy;
    }
}
