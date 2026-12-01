package me.antir.abilityframework.builtin.ability.api.combat;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.markers.combat.Guard;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Host hook for what a raised {@link Guard} is worth against one hit (per-defender or per-hit
 * factors the authored stance cannot express). Each modifier gets the incoming hit and the guarded
 * amount so far and returns the next amount:
 *
 * <pre>{@code
 * (incoming, guarded) -> incoming - (incoming - guarded) * armIntegrity  // scale the reduction
 * (incoming, guarded) -> guarded - skillBonus                            // flat extra mitigation
 * (incoming, guarded) -> incoming                                        // deny the guard
 * }</pre>
 *
 * <ul>
 * <li>All modifiers run in registration order; {@link GuardModifiers} clamps to {@code [0, incoming]}.</li>
 * <li>Blocks only: parries resolve before this is consulted.</li>
 * <li>This is the only place to change what a guard removes. A separate host reduction would stack
 *     multiplicatively with the guard's.</li>
 * <li>Runs inside a {@link DamageEventSystem}: reach components through {@code access} (the command
 *     buffer), not the store.</li>
 * </ul>
 */
public interface GuardModifier
{
    /**
     * @param store    for attribute and stat reads
     * @param access   the damage tick's command buffer, for components
     * @param attacker null for a hit with no living source
     * @param damage   read only; do not re-price it here
     * @param incoming what the hit was worth when it reached the guard
     * @param guarded  what it is worth so far; {@code incoming} is no reduction, 0 is fully negated
     * @return the new amount, expected in {@code [0, incoming]}
     */
    float modify(@Nonnull Store<EntityStore> store, @Nonnull ComponentAccessor<EntityStore> access,
                 @Nonnull Ref<EntityStore> defender, @Nullable Ref<EntityStore> attacker,
                 @Nonnull Damage damage, @Nonnull Guard guard, float incoming, float guarded);

    /**
     * A hit was guarded; the reduction is already on the event. The Java twin of the {@code Blocked}
     * signal, for host-side combat state.
     *
     * @param removed {@code incoming - guarded}
     */
    default void onBlock(@Nonnull Store<EntityStore> store, @Nonnull ComponentAccessor<EntityStore> access,
                         @Nonnull Ref<EntityStore> defender, @Nullable Ref<EntityStore> attacker,
                         @Nonnull Damage damage, @Nonnull Guard guard, float removed) {}

    /** The guard broke (upkeep unpaid; the blow lands unreduced). Fired before the component is removed. */
    default void onBreak(@Nonnull Store<EntityStore> store, @Nonnull ComponentAccessor<EntityStore> access,
                         @Nonnull Ref<EntityStore> defender, @Nullable Ref<EntityStore> attacker,
                         @Nonnull Damage damage, @Nonnull Guard guard) {}
}
