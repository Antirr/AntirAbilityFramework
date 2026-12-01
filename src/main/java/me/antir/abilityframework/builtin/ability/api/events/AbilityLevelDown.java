package me.antir.abilityframework.builtin.ability.api.events;

import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import com.hypixel.hytale.component.system.EcsEvent;

import javax.annotation.Nonnull;

/**
 * An ability lost one or more levels. Dispatched once on the owner after the row has moved (one event
 * for the whole drop; authored {@code OnLevelDown} blocks run per level). Not cancellable.
 *
 * <p>Listeners should take back anything a level-up granted that outlives a cast (stat modifiers,
 * passives, items); level-scaled numbers need no listener.
 */
public final class AbilityLevelDown extends EcsEvent
{
    @Nonnull
    private final AbilityKey key;
    private final int from;
    private final int to;

    public AbilityLevelDown(@Nonnull AbilityKey key, int from, int to)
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

    public int lost() {
        return this.from - this.to;
    }

    @Override
    public String toString() {
        return "AbilityLevelDown{" + this.key + " " + this.from + " -> " + this.to + "}";
    }
}
