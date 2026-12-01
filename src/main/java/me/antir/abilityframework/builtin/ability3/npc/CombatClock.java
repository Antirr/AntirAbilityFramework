package me.antir.abilityframework.builtin.ability3.npc;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;

/**
 * Self-resetting fight clock for AI decisions: {@link #seconds} is called every time a
 * combat evaluation touches it, and a gap longer than the reset window means the fight
 * ended and a new one is starting. No system maintains it — the read IS the upkeep
 * (the CAE only evaluates while in combat, so out-of-combat time becomes the gap).
 * Transient, non-persistent.
 */
public class CombatClock implements Component<EntityStore>
{
    public long firstSeenNanos;
    public long lastSeenNanos;

    public static ComponentType<EntityStore, CombatClock> getComponentType() {
        return AbilitiesModule.combatClockType();
    }

    /** Seconds this fight has been running, restarting after {@code resetGapSeconds} of silence. */
    public double seconds(long nowNanos, double resetGapSeconds)
    {
        if (lastSeenNanos == 0L || nowNanos - lastSeenNanos > (long) (resetGapSeconds * 1.0e9)) firstSeenNanos = nowNanos;
        lastSeenNanos = nowNanos;
        return (nowNanos - firstSeenNanos) / 1.0e9;
    }

    @Override
    public Component<EntityStore> clone()
    {
        CombatClock copy = new CombatClock();
        copy.firstSeenNanos = firstSeenNanos;
        copy.lastSeenNanos = lastSeenNanos;
        return copy;
    }
}
