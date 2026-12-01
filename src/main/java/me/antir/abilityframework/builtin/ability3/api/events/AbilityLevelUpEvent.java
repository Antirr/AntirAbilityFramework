package me.antir.abilityframework.builtin.ability3.api.events;

import com.hypixel.hytale.component.system.EcsEvent;

/**
 * Fired on the owning entity AFTER an ability gains one or more levels (the book is
 * already updated when listeners run). One event covers the whole jump — compare
 * {@link #oldLevel}/{@link #newLevel} for multi-level grants.
 */
public class AbilityLevelUpEvent extends EcsEvent
{
    public final String abilityId;
    /** The ability slot that levelled. */
    public final int slot;
    public final int oldLevel;
    public final int newLevel;

    public AbilityLevelUpEvent(String abilityId, int slot, int oldLevel, int newLevel)
    {
        this.abilityId = abilityId;
        this.slot = slot;
        this.oldLevel = oldLevel;
        this.newLevel = newLevel;
    }
}
