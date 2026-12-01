package me.antir.abilityframework.builtin.ability.api.events;

import com.hypixel.hytale.component.system.CancellableEcsEvent;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.data.leveling.XpKinds;

import javax.annotation.Nonnull;

/**
 * Dispatched on the learner before experience is banked; cancel or rewrite the amount. Raised once
 * per non-zero grant from any source, never for a probe.
 *
 * <p>A flat rate change belongs in an authored {@code Modifier} on the {@code Experience} tag; this is
 * for recipient rules, caps and redirects.
 */
public final class AbilityExperience extends CancellableEcsEvent
{
    @Nonnull
    private final AbilityKey key;
    private final int kind;
    private final float baseAmount;
    private float amount;

    public AbilityExperience(@Nonnull AbilityKey key, int kind, float amount)
    {
        this.key = key;
        this.kind = kind;
        this.baseAmount = amount;
        this.amount = amount;
    }

    /** The ability the experience lands on (the redirect target, when the tap named one). */
    @Nonnull
    public AbilityKey key() {
        return this.key;
    }

    @Nonnull
    public String abilityId() {
        return this.key.name();
    }

    /** An {@link XpKinds} id, or {@code Names.UNKNOWN} for a command or the {@code GrantExperience} verb. */
    public int kind() {
        return this.kind;
    }

    /** After {@code Experience}-tagged modifiers, before any listener. */
    public float baseAmount() {
        return this.baseAmount;
    }

    public float amount() {
        return this.amount;
    }

    public void setAmount(float amount)
    {
        this.amount = amount;
    }

    public void multiplyAmount(float multiplier)
    {
        this.amount *= multiplier;
    }

    @Override
    public String toString()
    {
        return "AbilityExperience{" + this.key + " +" + this.amount
            + " (" + XpKinds.nameOf(this.kind) + ")" + (isCancelled() ? ", cancelled}" : "}");
    }
}
