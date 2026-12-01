package me.antir.abilityframework.builtin.ability3.api.events;

import com.hypixel.hytale.component.system.CancellableEcsEvent;
import me.antir.abilityframework.builtin.ability3.util.AbilityProgression;

/**
 * Fired on the owning entity BEFORE ability experience is applied
 * ({@link AbilityProgression#grantExperience}), so consumers can scale the amount
 * (e.g. an XP-bonus trait) via {@link #setAmount}/{@link #multiplyAmount} or cancel
 * the grant entirely. The framework applies no multiplier itself — the base amount
 * is the unmodified value passed in.
 */
public class AbilityExperienceEvent extends CancellableEcsEvent
{
    private final int slot;
    private final String abilityId;
    private final int baseAmount;
    private int amount;

    public AbilityExperienceEvent(int slot, String abilityId, int amount)
    {
        this.slot = slot;
        this.abilityId = abilityId;
        this.baseAmount = amount;
        this.amount = amount;
    }

    /** The ability slot receiving the experience. */
    public int slot() {
        return slot;
    }

    public String abilityId() {
        return abilityId;
    }

    /** The unmodified amount passed to {@code grantExperience}. */
    public int baseAmount() {
        return baseAmount;
    }

    /** The (possibly adjusted) amount that will be applied unless cancelled. */
    public int amount() {
        return amount;
    }

    public void setAmount(int amount)
    {
        this.amount = amount;
    }

    /** Scales the current amount, rounding to the nearest int (e.g. an XP multiplier). */
    public void multiplyAmount(float multiplier)
    {
        this.amount = Math.round(this.amount * multiplier);
    }
}
