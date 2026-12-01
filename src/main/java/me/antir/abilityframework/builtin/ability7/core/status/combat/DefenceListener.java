package me.antir.abilityframework.builtin.ability7.core.status.combat;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nullable;

/**
 * The host seam on {@link Defend}: arithmetic and consequences a project owns (posture, limb-aware
 * guarding, a skill that widens a parry). One interface for guard and parry, every method defaulted;
 * listeners run in registration order and every one runs.
 *
 * <p>Scale the reduction, never the result: {@link #guarded} gets both what arrived and what the stance
 * left, so it can answer every {@link Guard.Mode} (scaling the result would make a {@code Set: 0} guard
 * better the harder the blow).
 */
public interface DefenceListener
{
    /** One answered hit. {@code angle} is degrees off the defender's facing. */
    record Hit(Store<EntityStore> store, CommandBuffer<EntityStore> commands, Ref<EntityStore> defender,
               @Nullable Ref<EntityStore> attacker, Damage damage, float angle, long now) {}

    /** May this window deflect this hit? Any false is final; the guard then gets its turn. */
    default boolean parryable(Hit hit, Parry parry) {
        return true;
    }

    /** A deflect landed: the hit is cancelled. Runs before the authored {@code OnParry}. */
    default void parried(Hit hit, Parry parry, float prevented, float timing) {}

    /** What the guard lets through, after its own {@link Guard#apply}; return it unchanged to pass. */
    default float guarded(Hit hit, Guard guard, float answerable, float guarded) {
        return guarded;
    }

    /** A guarded hit went through the guard: {@code removed} is what the guard stopped. */
    default void blocked(Hit hit, Guard guard, float removed) {}

    /** The guard came down: unpaid upkeep, or a {@code Breaks} blow. */
    default void broke(Hit hit, Guard guard) {}

    /** A perilous blow beat a raised defence. {@code landed} got through; {@code removed} was stopped. */
    default void pierced(Hit hit, Perilous perilous, float landed, float removed) {}
}
