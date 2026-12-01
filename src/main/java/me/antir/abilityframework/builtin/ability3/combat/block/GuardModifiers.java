package me.antir.abilityframework.builtin.ability3.combat.block;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Registry of {@link GuardModifier}s. Registration order is application order and every modifier
 * runs — unlike {@link BlockingProviders}, where the first answer wins, because these COMPOSE: a
 * maimed arm and a practised fighter are both true at once. Copy-on-write: registration happens at
 * plugin setup, application happens per damage event.
 *
 * <p>With nothing registered the guard is worth exactly what {@link GuardAction} authored, which is
 * what every existing guard already assumed — so this is invisible until a host mod opts in.
 */
public final class GuardModifiers
{
    private static final List<GuardModifier> MODIFIERS = new CopyOnWriteArrayList<>();

    private GuardModifiers() {}

    public static void register(@Nonnull GuardModifier modifier)
    {
        MODIFIERS.add(modifier);
    }

    public static void unregister(@Nonnull GuardModifier modifier)
    {
        MODIFIERS.remove(modifier);
    }

    /** True when nothing is registered — lets a caller skip building arguments it would not use. */
    public static boolean isEmpty() {
        return MODIFIERS.isEmpty();
    }

    /**
     * Runs every modifier in registration order, threading the multiplier through them, and clamps
     * the result into {@code [0, 1]}. The clamp is here rather than in each modifier so a host cannot
     * accidentally turn a guard into an amplifier — a guard may fail to help, never make a hit worse.
     */
    public static float apply(@Nonnull Store<EntityStore> store, @Nonnull ComponentAccessor<EntityStore> accessor,
                              @Nonnull Ref<EntityStore> defender, @Nonnull Ref<EntityStore> attacker,
                              @Nonnull Damage damage, @Nonnull GuardState guard, float multiplier)
    {
        float value = multiplier;
        for (GuardModifier modifier : MODIFIERS)
            value = modifier.modify(store, accessor, defender, attacker, damage, guard, value);
        return Math.clamp(value, 0f, 1f);
    }

    /** Tells every modifier a hit was parried — see {@link GuardModifier#onParry}. */
    public static void parried(@Nonnull Store<EntityStore> store, @Nonnull ComponentAccessor<EntityStore> accessor,
                               @Nonnull Ref<EntityStore> defender, @Nonnull Ref<EntityStore> attacker,
                               @Nonnull Damage damage, @Nonnull GuardState guard)
    {
        for (GuardModifier modifier : MODIFIERS)
            modifier.onParry(store, accessor, defender, attacker, damage, guard);
    }

    /** Tells every modifier the guard broke — see {@link GuardModifier#onBreak}. */
    public static void broke(@Nonnull Store<EntityStore> store, @Nonnull ComponentAccessor<EntityStore> accessor,
                             @Nonnull Ref<EntityStore> defender, @Nonnull Ref<EntityStore> attacker,
                             @Nonnull Damage damage, @Nonnull GuardState guard)
    {
        for (GuardModifier modifier : MODIFIERS)
            modifier.onBreak(store, accessor, defender, attacker, damage, guard);
    }
}
