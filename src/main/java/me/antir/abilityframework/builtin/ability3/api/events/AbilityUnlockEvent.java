package me.antir.abilityframework.builtin.ability3.api.events;

import com.hypixel.hytale.component.system.CancellableEcsEvent;

/**
 * Fired on the owning entity by AbilityUnlockService just BEFORE a one-shot unlock is
 * committed (its {@code Unlock.Require} has been met but {@code book.learn} hasn't run yet),
 * so story/quest gating can veto via {@link #setCancelled}. A vetoed unlock is simply
 * re-attempted on the next reevaluation, so the gate holds until a listener stops cancelling.
 */
public class AbilityUnlockEvent extends CancellableEcsEvent
{
    public final String abilityId;
    /** The level the ability will be learned at. */
    public final int level;

    public AbilityUnlockEvent(String abilityId, int level)
    {
        this.abilityId = abilityId;
        this.level = level;
    }
}
