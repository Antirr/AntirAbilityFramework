package me.antir.abilityframework.builtin.ability.npc;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;

/**
 * A self-resetting fight clock, not persisted. No system ticks it: each {@link #seconds} read is the
 * upkeep, and since the evaluator only runs in combat, a gap longer than the reset window starts a new fight.
 */
public final class CombatClock implements Component<EntityStore>
{
    public long firstSeenNanos;
    public long lastSeenNanos;

    public static ComponentType<EntityStore, CombatClock> getComponentType() {
        return AbilityModule.get().getCombatClockComponentType();
    }

    /** Restarts after {@code resetGapSeconds} of silence. */
    public double seconds(long nowNanos, double resetGapSeconds)
    {
        if (this.lastSeenNanos == 0L || nowNanos - this.lastSeenNanos > (long) (resetGapSeconds * 1.0e9))
            this.firstSeenNanos = nowNanos;

        this.lastSeenNanos = nowNanos;
        return (nowNanos - this.firstSeenNanos) / 1.0e9;
    }

    @Override
    public Component<EntityStore> clone()
    {
        CombatClock copy = new CombatClock();
        copy.firstSeenNanos = this.firstSeenNanos;
        copy.lastSeenNanos = this.lastSeenNanos;
        return copy;
    }
}
