package me.antir.abilityframework.builtin.ability.api.events;

import com.hypixel.hytale.component.system.EcsEvent;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.data.unlock.Unlocks;

import javax.annotation.Nonnull;

/**
 * An {@code Unlock} gate opened, dispatched once on the entity after the row moved into the library.
 * Not cancellable: a veto would leave the requirement satisfied and re-fire on every poll; add a
 * requirement to the gate instead. The framework announces nothing; the host does from here.
 *
 * <p>{@code granted} is true only for an {@code "Auto": true} gate nobody had claimed (the gate gave
 * the ability rather than releasing a claim).
 */
public final class AbilityUnlocked extends EcsEvent
{
    @Nonnull
    private final AbilityKey key;
    private final int moveIndex;
    private final int level;
    private final boolean granted;

    public AbilityUnlocked(@Nonnull AbilityKey key, int moveIndex, int level, boolean granted)
    {
        this.key = key;
        this.moveIndex = moveIndex;
        this.level = level;
        this.granted = granted;
    }

    @Nonnull
    public AbilityKey key() {
        return this.key;
    }

    @Nonnull
    public String abilityId() {
        return this.key.name();
    }

    /** Declaration index, or {@link Unlocks#ABILITY} for the ability itself. */
    public int moveIndex() {
        return this.moveIndex;
    }

    public boolean isAbility() {
        return this.moveIndex == Unlocks.ABILITY;
    }

    public int level() {
        return this.level;
    }

    public boolean granted() {
        return this.granted;
    }

    @Override
    public String toString()
    {
        return "AbilityUnlocked{" + this.key
            + (isAbility() ? "" : " move " + this.moveIndex) + (this.granted ? ", granted}" : "}");
    }
}
