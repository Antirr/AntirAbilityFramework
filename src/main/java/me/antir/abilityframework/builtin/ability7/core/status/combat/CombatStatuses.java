package me.antir.abilityframework.builtin.ability7.core.status.combat;

import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.core.status.StatusType;
import me.antir.abilityframework.builtin.ability7.core.status.Statuses;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The combat statuses Ability7 ships, and the listeners on them. All four are session-only and cleared
 * by death.
 *
 * <ul>
 * <li>{@link #DEFENDING} ({@code Guard}, {@code Parry}) is the query {@link Defend} runs on: a hit on
 *     anyone else never reaches it.</li>
 * <li>{@link #CROWD_CONTROL} ({@code Stunned}) for {@code Status(CrowdControl)}; a host adds its own
 *     families for its own statuses.</li>
 * </ul>
 */
public final class CombatStatuses
{
    public static StatusType<Guard> GUARD;
    public static StatusType<Parry> PARRY;
    public static StatusType<Stunned> STUNNED;
    public static StatusType<Perilous> PERILOUS;
    public static Statuses.Family DEFENDING;
    public static Statuses.Family CROWD_CONTROL;

    private static final List<DefenceListener> LISTENERS = new CopyOnWriteArrayList<>();

    private CombatStatuses() {}

    public static void register(ComponentRegistryProxy<EntityStore> registry)
    {
        GUARD = Statuses.register(registry, "Guard", Guard.class, Guard::new, Statuses.Lifetime.SESSION);
        PARRY = Statuses.register(registry, "Parry", Parry.class, Parry::new, Statuses.Lifetime.SESSION);
        STUNNED = Statuses.register(registry, "Stunned", Stunned.class, Stunned::new, Statuses.Lifetime.SESSION);
        PERILOUS = Statuses.register(registry, "Perilous", Perilous.class, Perilous::new, Statuses.Lifetime.SESSION);
        DEFENDING = Statuses.family("Defending", GUARD, PARRY);
        CROWD_CONTROL = Statuses.family("CrowdControl", STUNNED);
        registry.registerSystem(new Defend());
    }

    /** Adds a host listener; run in registration order. */
    public static void listen(DefenceListener listener)
    {
        if (listener != null && !LISTENERS.contains(listener)) LISTENERS.add(listener);
    }

    static List<DefenceListener> listeners() {
        return LISTENERS;
    }
}
