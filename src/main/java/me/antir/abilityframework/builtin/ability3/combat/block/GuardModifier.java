package me.antir.abilityframework.builtin.ability3.combat.block;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;

/**
 * A host mod's say in what a raised guard is WORTH against one particular hit.
 *
 * <p>{@link GuardAction} authors the guard's own numbers — cone, parry window, mitigation — and those
 * are properties of the STANCE. What they cannot express is anything that varies per defender or per
 * hit: how much arm is left to block with, how practised this fighter is, whether the incoming
 * attack is the kind a guard has any answer to. Those are the host's business, and this is where the
 * host states them.
 *
 * <p>Each registered modifier receives the multiplier decided so far and returns the next one, so
 * they compose in registration order and each expresses itself in whatever shape is natural:
 *
 * <pre>{@code
 * // scale the REDUCTION — a maimed guard removes proportionally less
 * multiplier -> 1f - (1f - multiplier) * armIntegrity
 *
 * // remove more outright — skill is worth flat extra mitigation
 * multiplier -> Math.max(0f, multiplier - skillBonus)
 * }</pre>
 *
 * <p><b>Blocks only, never parries.</b> A perfect parry is a read, not a wall: it does not depend on
 * how much of the defender is intact and it is not made better by being stronger, so it is resolved
 * before this is ever consulted. Keeping the seam to the sustained block is what stops "guard
 * quality" from quietly becoming "parry quality".
 *
 * <p>Called from inside {@link GuardSystem}, a {@link DamageEventSystem} — so implementations get a
 * {@link ComponentAccessor} (the tick's command buffer) and must not reach around it into the store
 * for anything another system may have queued a change to this tick.
 */
public interface GuardModifier
{
    /**
     * The incoming-damage multiplier after this modifier has had its say.
     *
     * @param store      the entity store, for attribute and stat reads
     * @param accessor   the damage tick's component accessor — the right way to reach COMPONENTS
     * @param defender   the entity holding the guard
     * @param attacker   the entity that swung; never null (non-entity damage never reaches a guard)
     * @param damage     the hit being resolved — read it, do not re-price it here
     * @param guard      the live guard state, for the stance's own authored numbers
     * @param multiplier what the guard is worth so far; 1 = no reduction, 0 = fully negated
     * @return the new multiplier, expected in {@code [0, 1]}
     */
    float modify(@Nonnull Store<EntityStore> store, @Nonnull ComponentAccessor<EntityStore> accessor,
                 @Nonnull Ref<EntityStore> defender, @Nonnull Ref<EntityStore> attacker,
                 @Nonnull Damage damage, @Nonnull GuardState guard, float multiplier);

    /**
     * A hit was PARRIED — the window answered it, the negation and any reflect have already happened.
     *
     * <p>Here rather than on a signal because a signal drives authored MOVES, and some guards have no
     * ability behind them to author on (an engine-native block raised by a host mod's bridge). A host
     * that tracks combat state in Java — a posture meter, a counter window, an analytics counter —
     * needs the moment itself, whoever raised the guard.
     */
    default void onParry(@Nonnull Store<EntityStore> store, @Nonnull ComponentAccessor<EntityStore> accessor,
                         @Nonnull Ref<EntityStore> defender, @Nonnull Ref<EntityStore> attacker,
                         @Nonnull Damage damage, @Nonnull GuardState guard) {}

    /**
     * The guard BROKE on this hit — the defender could not pay its stamina, so the hit landed
     * unreduced and the guard was stripped. Fired before the guard component is gone.
     */
    default void onBreak(@Nonnull Store<EntityStore> store, @Nonnull ComponentAccessor<EntityStore> accessor,
                         @Nonnull Ref<EntityStore> defender, @Nonnull Ref<EntityStore> attacker,
                         @Nonnull Damage damage, @Nonnull GuardState guard) {}
}
