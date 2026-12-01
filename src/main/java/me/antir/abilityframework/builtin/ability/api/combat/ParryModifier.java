package me.antir.abilityframework.builtin.ability.api.combat;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.markers.combat.Parry;
import me.antir.abilityframework.builtin.ability.components.markers.combat.Perilous;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Host hook for parries. A parry is binary, so unlike {@link GuardModifier} there is no amount to
 * thread: it asks whether a blow may be parried and reports what happened. The Java twin of the
 * {@code Parried} signal, for host-side combat state (posture, wear).
 *
 * <ul>
 * <li>All modifiers run in registration order, except {@link #parryable}, where any false is final.</li>
 * <li>Runs inside a {@code DamageEventSystem}: reach components through {@code access}, not the store.</li>
 * </ul>
 *
 * @see ParryModifiers for registering one
 */
public interface ParryModifier
{
    /**
     * Whether this blow may be deflected, asked before the window is consumed. False leaves the window
     * open for the next hit. For rules {@link Perilous} cannot author (unanswerable damage types, etc.).
     *
     * @param attacker null for a hit with no living source
     */
    default boolean parryable(@Nonnull Store<EntityStore> store, @Nonnull ComponentAccessor<EntityStore> access,
                              @Nonnull Ref<EntityStore> defender, @Nullable Ref<EntityStore> attacker,
                              @Nonnull Damage damage, @Nonnull Parry parry) {
        return true;
    }

    /**
     * A blow was deflected; the cancel is on the event and the window is spent.
     *
     * @param prevented what the blow would have been worth
     * @param timing    1 on the window's opening frame falling to 0 at its close, 0 for a chained
     *                  deflect; the same value as the {@code Timing} channel
     */
    default void onParry(@Nonnull Store<EntityStore> store, @Nonnull ComponentAccessor<EntityStore> access,
                         @Nonnull Ref<EntityStore> defender, @Nullable Ref<EntityStore> attacker,
                         @Nonnull Damage damage, @Nonnull Parry parry, float prevented, float timing) {}

    /**
     * A {@link Perilous} blow got through a defence that was up (window or stance). Never fired for an
     * undefended hit.
     *
     * @param landed  what got through
     * @param removed what the defence still took off, 0 when ignored outright
     */
    default void onPierced(@Nonnull Store<EntityStore> store, @Nonnull ComponentAccessor<EntityStore> access,
                           @Nonnull Ref<EntityStore> defender, @Nullable Ref<EntityStore> attacker,
                           @Nonnull Damage damage, @Nonnull Perilous perilous, float landed, float removed) {}
}
