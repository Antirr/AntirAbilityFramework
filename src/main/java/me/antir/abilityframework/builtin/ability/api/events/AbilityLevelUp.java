package me.antir.abilityframework.builtin.ability.api.events;

import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import com.hypixel.hytale.component.system.EcsEvent;

import javax.annotation.Nonnull;

/**
 * An ability gained one or more levels, from any source (curve, skill tree, command). Dispatched once
 * on the learner after the row has moved (one event for the whole jump; authored {@code OnLevelUp}
 * blocks run per level). Not cancellable: to stop a level, cancel the {@link AbilityExperience}.
 */
public final class AbilityLevelUp extends EcsEvent
{
    @Nonnull
    private final AbilityKey key;
    private final int from;
    private final int to;

    public AbilityLevelUp(@Nonnull AbilityKey key, int from, int to)
    {
        this.key = key;
        this.from = from;
        this.to = to;
    }

    @Nonnull
    public AbilityKey key() {
        return this.key;
    }

    @Nonnull
    public String abilityId() {
        return this.key.name();
    }

    public int from() {
        return this.from;
    }

    public int to() {
        return this.to;
    }

    @Override
    public String toString() {
        return "AbilityLevelUp{" + this.key + " " + this.from + " -> " + this.to + "}";
    }
}
